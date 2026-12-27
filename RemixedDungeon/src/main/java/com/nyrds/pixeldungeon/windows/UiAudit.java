package com.nyrds.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.watabou.noosa.Camera;
import com.watabou.noosa.ColorBlock;
import com.watabou.noosa.Gizmo;
import com.watabou.noosa.Group;
import com.watabou.noosa.NinePatch;
import com.watabou.noosa.Scene;
import com.watabou.noosa.Text;
import com.watabou.noosa.SystemTextBase;
import com.watabou.noosa.TouchArea;
import com.watabou.noosa.particles.Emitter;
import com.watabou.noosa.ui.Button;
import com.watabou.noosa.ui.Component;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.ScrollPane;
import com.watabou.pixeldungeon.ui.Window;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.nyrds.platform.util.TrackedRuntimeException;
import com.nyrds.platform.util.StringsManager;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Generic UI audit: walks ANY window's element tree and reports every
 * element's rect + text content, flagging over/underflow against the window
 * frame, text outgrowing its parent widget, sibling overlaps and elements
 * rendered outside the physical screen. The all-window counterpart of
 * ScriptedWindow.overflowDump (which only sees a ScriptedWindow's own built
 * widgets): java windows have no other overflow checking at all.
 *
 * Consumed by /debug/ui_tree and /debug/open_window ("audit" field) and the
 * ui_audit python harness.
 */
public class UiAudit {

	// same allowances as ScriptedWindow.overflowDump: boxes count a trailing
	// gap after every row (padBottom convention) and window height truncates
	// to int, so a sub-2.5px overhang on the right/bottom is bookkeeping, and
	// a sub-0.5px negative offset is float noise
	private static final float NEG_EPS = 0.5f;
	private static final float POS_EPS = 2.5f;

	public static JSONObject dumpSceneWindows() {
		return dumpSceneWindows(true);
	}

	// withRects: include elementRects in every dumped window - the ui_tree
	// handler wants the full layout map (its consumers read rects, not just
	// verdicts); the open_window sweep stays on the lean dump
	public static JSONObject dumpSceneWindows(boolean withRects) {
		try {
			return dumpSceneWindowsImpl(withRects);
		} catch (JSONException e) {
			throw new TrackedRuntimeException(e);
		}
	}

	// android's org.json throws a checked JSONException from put, the desktop
	// library's does not - the throwing internals sit behind the wrappers
	private static JSONObject dumpSceneWindowsImpl(boolean withRects) throws JSONException {
		JSONObject resp = new JSONObject();
		Camera ui = PixelScene.uiCamera;
		if (ui != null) {
			resp.put("ui", Math.round(ui.width) + "x" + Math.round(ui.height));
			resp.put("game", GameLoop.width + "x" + GameLoop.height);
		}

		List<Window> found = new ArrayList<>();
		Scene scene = GameLoop.scene();
		if (scene != null) {
			collect(scene, found, 0);
		}
		JSONArray windows = new JSONArray();
		for (Window w : found) {
			windows.put(dumpWindow(w, withRects));
		}
		resp.put("windows", windows);
		return resp;
	}

	// the topmost (last-added, still live) window in the scene - the sample
	// the debug endpoints just opened
	public static Window topWindow() {
		Scene scene = GameLoop.scene();
		if (scene == null) {
			return null;
		}
		List<Window> found = new ArrayList<>();
		collect(scene, found, 0);
		return found.isEmpty() ? null : found.get(found.size() - 1);
	}

	// debug (/debug/window_tap hit report): the deepest VISIBLE content
	// element of wnd whose rect contains the window-local point (x,y) - the
	// same units every dump reports. Tells a test what its tap landed on
	// (button label, tab, grid cell) without a screenshot.
	public static JSONObject elementAt(Window wnd, float x, float y) {
		try {
			return elementAtImpl(wnd, x, y);
		} catch (JSONException e) {
			throw new TrackedRuntimeException(e);
		}
	}

	private static JSONObject elementAtImpl(Window wnd, float x, float y) throws JSONException {
		Set<Gizmo> scrolled = new HashSet<>();
		collectScrollContents(wnd, scrolled, 0);
		Gizmo[] best = {null};
		int[] bestDepth = {-1};
		findElementAt(wnd, scrolled, x, y, 0, bestDepth, best, null);
		if (!(best[0] instanceof IPlaceable)) {
			return null;
		}
		IPlaceable p = (IPlaceable) best[0];
		JSONObject rec = new JSONObject();
		rec.put("c", nameOf(best[0]));
		rec.put("x", Math.round(p.getX()));
		rec.put("y", Math.round(p.getY()));
		rec.put("w", Math.round(p.width()));
		rec.put("h", Math.round(p.height()));
		if (best[0] instanceof Text) {
			rec.put("text", snippet(((Text) best[0]).text()));
		}
		if (scrolled.contains(best[0])) {
			rec.put("scrolled", true);
		}
		return rec;
	}

	// clip = the ScrollPane viewport the subtree lives under (null = none): a
	// scrolled-out row still carries its window-local rect, but a tap can only
	// land on what the pane shows
	private static void findElementAt(Group group, Set<Gizmo> scrolled,
	                                  float x, float y, int depth, int[] bestDepth, Gizmo[] best,
	                                  Component clip) {
		if (depth > 16) {
			return;
		}
		for (Gizmo g : group.getMembersSnapshot()) {
			if (g instanceof NinePatch || g instanceof TouchArea || g instanceof Emitter) {
				continue; // same skip list as walk(): not content
			}
			if (g instanceof ScrollPane) {
				// the pane itself is an invisible viewport; its content is
				// reachable only inside the pane's rect
				Component content = ((ScrollPane) g).content();
				if (content instanceof Group) {
					findElementAt((Group) content, scrolled, x, y, depth + 1, bestDepth, best, (ScrollPane) g);
				}
				continue;
			}
			String cls = g.getClass().getSimpleName();
			if (cls.equals("Speck") || cls.contains("HeroSprite")) {
				continue;
			}
			if (g instanceof IPlaceable && chainVisible(g)
					&& (clip == null || (x >= clip.getX() && x < clip.getX() + clip.width()
					&& y >= clip.getY() && y < clip.getY() + clip.height()))) {
				IPlaceable p = (IPlaceable) g;
				if (x >= p.getX() && x < p.getX() + p.width() && y >= p.getY() && y < p.getY() + p.height()) {
					if (depth > bestDepth[0]) {
						bestDepth[0] = depth;
						best[0] = g;
					}
				}
			}
			if (g instanceof Group) {
				findElementAt((Group) g, scrolled, x, y, depth + 1, bestDepth, best, clip);
			}
		}
	}

	// collect windows from the scene tree regardless of sceneMode (the
	// levelsTest-gated Scene.enumerateWindows would leave the list stale)
	private static void collect(Group group, List<Window> found, int depth) {
		if (depth > 12) {
			return;
		}
		for (Gizmo g : group.getMembersSnapshot()) {
			if (g instanceof Window) {
				found.add((Window) g);
			} else if (g instanceof Group) {
				collect((Group) g, found, depth + 1);
			}
		}
	}

	public static JSONObject dumpWindow(Window wnd) {
		return dumpWindow(wnd, false);
	}

	// withRects also dumps every content element's rect ("elementRects"):
	// class + window-local rect + hidden/scrolled flags. Off by default -
	// the open_window sweep would carry the extra payload 3300 times; the
	// harness asks for it when it wants the full layout map.
	public static JSONObject dumpWindow(Window wnd, boolean withRects) {
		try {
			return dumpWindowImpl(wnd, withRects);
		} catch (JSONException e) {
			throw new TrackedRuntimeException(e);
		}
	}

	private static JSONObject dumpWindowImpl(Window wnd, boolean withRects) throws JSONException {
		JSONObject resp = new JSONObject();
		resp.put("class", wnd.getClass().getSimpleName());
		if (wnd instanceof ScriptedWindow) {
			resp.put("id", ((ScriptedWindow) wnd).getScriptedId());
		}
		resp.put("width", wnd.getWidth());
		resp.put("height", wnd.getHeight());

		Camera cam = wnd.camera();
		if (cam != null) {
			JSONObject screenRect = new JSONObject();
			screenRect.put("x", cam.x);
			screenRect.put("y", cam.y);
			screenRect.put("w", Math.round(cam.screenWidth()));
			screenRect.put("h", Math.round(cam.screenHeight()));
			resp.put("screenRect", screenRect);
			// how window-local rects map onto screenRect: the content origin
			// inside the chrome, and the framebuffer pixels per unit
			resp.put("originX", wnd.contentOffsetX());
			resp.put("originY", wnd.contentOffsetY());
			resp.put("zoom", wnd.unitZoom());
		}

		Camera ui = PixelScene.uiCamera;
		if (ui != null) {
			resp.put("ui", Math.round(ui.width) + "x" + Math.round(ui.height));
			resp.put("fits", wnd.getWidth() <= ui.width + NEG_EPS && wnd.getHeight() <= ui.height + NEG_EPS);
		}

		List<String> violations = new ArrayList<>();
		List<JSONObject> texts = new ArrayList<>();
		Set<Gizmo> scrolled = new HashSet<>();
		int[] elementCount = {0};
		JSONArray elementRects = withRects ? new JSONArray() : null;

		// scroll pane content is clipped by the pane's own content camera by
		// design - exempt those subtrees from the frame/text-fit checks. The
		// content is NOT necessarily the pane's tree child (a common pattern
		// adds the content component to the window and only points the pane
		// at it), so find every pane in the tree first
		collectScrollContents(wnd, scrolled, 0);

		// tabbed windows draw their tab strip BELOW the window height by
		// design (WndTabbed extends the window camera downward by tabHeight)
		// - exempt the strip subtree from the frame checks
		Set<Gizmo> tabStrip = new HashSet<>();
		collectTabStrip(wnd, tabStrip, 0);
		scrolled.addAll(tabStrip);

		walk(wnd, wnd, scrolled, violations, texts, elementCount, elementRects, 0);
		checkSiblingOverlaps(wnd, scrolled, violations);

		resp.put("elements", elementCount[0]);
		if (withRects) {
			resp.put("elementRects", elementRects);
		}
		resp.put("violations", String.join(" | ", violations));
		// an explicit JSONArray: android's org.json stores a bare List as a
		// string, the desktop build's wraps it (the harnesses read records)
		resp.put("texts", new JSONArray(texts));
		resp.put("overflow", violations.isEmpty() ? "" : String.join("; ", violations));
		return resp;
	}

	private static void walk(Window wnd, Group group, Set<Gizmo> scrolled,
	                         List<String> violations, List<JSONObject> texts,
	                         int[] elementCount, JSONArray elementRects, int depth) throws JSONException {
		if (depth > 16) {
			return;
		}
		for (Gizmo g : group.getMembersSnapshot()) {
			elementCount[0]++;

			if (g instanceof NinePatch || g instanceof TouchArea || g instanceof Emitter) {
				// frame / interaction / particle layers, not content
				continue;
			}
			if (g instanceof ScrollPane) {
				// the pane itself is an invisible viewport (its rect may
				// extend past the window by design slack), but its rows ARE
				// content: descend, so elementRects / elementAt / the text
				// records cover them. Every member sits in `scrolled`, so
				// the frame checks below still skip them.
				Component content = ((ScrollPane) g).content();
				if (content instanceof Group) {
					walk(wnd, (Group) content, scrolled, violations, texts, elementCount, elementRects, depth + 1);
				}
				continue;
			}
			String cls = g.getClass().getSimpleName();
			boolean decorative = cls.equals("Speck") || cls.contains("HeroSprite");
			if (decorative) {
				// shimmer particles / the chrome-corner avatar: a background layer that overlaps the content and pokes
				// past the frame by design (the window camera clips it)
				continue;
			}

			if (!(g instanceof IPlaceable)) {
				if (g instanceof Group) {
					walk(wnd, (Group) g, scrolled, violations, texts, elementCount, elementRects, depth + 1);
				}
				continue;
			}

			IPlaceable p = (IPlaceable) g;
			float w = p.width();
			float h = p.height();
			float x = p.getX();
			float y = p.getY();

			if (elementRects != null) {
				JSONObject rec = new JSONObject();
				rec.put("c", nameOf(g));
				rec.put("x", Math.round(x));
				rec.put("y", Math.round(y));
				rec.put("w", Math.round(w));
				rec.put("h", Math.round(h));
				if (!chainVisible(g)) {
					rec.put("hidden", true);
				}
				if (scrolled.contains(g)) {
					rec.put("scrolled", true);
				}
				elementRects.put(rec);
			}

			if (g instanceof Text) {
				Text t = (Text) g;
				w = t.width(); // forces measure
				h = t.height();
				texts.add(textRecord(t, x, y, w, h, scrolled.contains(g)));
				if (!t.text().isEmpty() && t.lines() == 0 && !scrolled.contains(g) && chainVisible(g)) {
					// a multiline SystemText without maxWidth measures to zero
					// and renders NOTHING - the text silently disappears
					violations.add("Text '" + snippet(t.text()) + "' unmeasured (no maxWidth, renders empty)");
				}
			}

			if (scrolled.contains(g)) {
				continue;
			}

			if (w > 0 || h > 0) {
				if (x < -NEG_EPS || y < -NEG_EPS
						|| x + w > wnd.getWidth() + POS_EPS || y + h > wnd.getHeight() + POS_EPS) {
					if (g instanceof BasicBox && ((BasicBox) g).contentRight() <= wnd.getWidth() + POS_EPS) {
						// alignWidth HBox counts its computed spread gap as
						// width - judge those by the children
					} else {
						violations.add(nameOf(g) + " sticks out of "
								+ wnd.getWidth() + "x" + wnd.getHeight()
								+ " @(" + fmt(x) + "," + fmt(y) + " " + fmt(w) + "x" + fmt(h) + ")");
					}
				}
			}

			if (g instanceof Text && !((Text) g).text().isEmpty()
					&& g.getParent() instanceof Component) {
				Component host = (Component) g.getParent();
				// text wider/taller than the widget that hosts it = a label
				// cut off by its button/box edge
				if (host.width() > 0 && host.height() > 0 && !(host instanceof BasicBox)
						&& (w > host.width() + POS_EPS || h > host.height() + POS_EPS
						|| x < host.getX() - NEG_EPS || y < host.getY() - NEG_EPS
						|| x + w > host.getX() + host.width() + POS_EPS
						|| y + h > host.getY() + host.height() + POS_EPS)) {
					violations.add("Text '" + snippet(((Text) g).text()) + "' out of "
							+ nameOf(host));
				}
			}

			if (g instanceof Group) {
				walk(wnd, (Group) g, scrolled, violations, texts, elementCount, elementRects, depth + 1);
			}
		}
	}

	// any widget whose class is a tab (STab / RankingTab / WndTabbed.Tab)
	// anchors the tab strip; its children (icons, labels) hang with it
	private static void collectTabStrip(Group group, Set<Gizmo> strip, int depth) {
		if (depth > 16) {
			return;
		}
		for (Gizmo g : group.getMembersSnapshot()) {
			// real strip buttons only: the Tab hierarchy + ScriptedWindow's
			// private STab. NOT *Tab extends Group (DonateTab et al are tab
			// PAGE contents and must keep their frame checks)
			if (g instanceof com.watabou.pixeldungeon.windows.elements.Tab
					|| g.getClass().getSimpleName().equals("STab")) {
				strip.add(g);
				if (g instanceof Group) {
					markScrolled((Group) g, strip, 0);
				}
				continue;
			}
			if (g instanceof Group) {
				collectTabStrip((Group) g, strip, depth + 1);
			}
		}
	}

	private static void collectScrollContents(Group group, Set<Gizmo> scrolled, int depth) {
		if (depth > 16) {
			return;
		}
		for (Gizmo g : group.getMembersSnapshot()) {
			if (g instanceof ScrollPane) {
				Component content = ((ScrollPane) g).content();
				scrolled.add(content);
				if (content instanceof Group) {
					markScrolled((Group) content, scrolled, 0);
				}
			}
			if (g instanceof Group) {
				collectScrollContents((Group) g, scrolled, depth + 1);
			}
		}
	}

	private static void markScrolled(Group group, Set<Gizmo> scrolled, int depth) {
		scrolled.add(group);
		if (depth > 16) {
			return;
		}
		for (Gizmo g : group.getMembersSnapshot()) {
			scrolled.add(g);
			if (g instanceof Group) {
				markScrolled((Group) g, scrolled, depth + 1);
			}
		}
	}

	// pairwise overlap among each group's direct children (containment and
	// parent/child pairs are normal layering, only true content collisions
	// are reported) - same semantics as ScriptedWindow.overflowDump
	private static void checkSiblingOverlaps(Window wnd, Set<Gizmo> scrolled, List<String> violations) {
		checkGroupOverlaps(wnd, scrolled, violations, 0);
	}

	// the keyboard digit badge sits at the button's top-right corner BY
	// DESIGN and a full icon+label row legitimately reaches under it - not a
	// layout defect (bd hpa1: the ru difficulty picker flagged it)
	private static boolean isKeyHintBadge(Gizmo g) {
		return g.getParent() instanceof Button
				&& ((Button) g.getParent()).keyHintBadge() == g;
	}

	private static void checkGroupOverlaps(Group group, Set<Gizmo> scrolled, List<String> violations, int depth) {
		if (depth > 16) {
			return;
		}
		List<Gizmo> members = new ArrayList<>();
		for (Gizmo g : group.getMembersSnapshot()) {
			if (!(g instanceof IPlaceable) || g instanceof NinePatch
					|| g instanceof TouchArea || g instanceof Emitter
					|| g instanceof ScrollPane
					|| scrolled.contains(g) || g instanceof ColorBlock) {
				// scroll-clipped content overlaps its own pane by design;
				// ColorBlock is a background/shadow layer drawn under text
				continue;
			}
			String ocls = g.getClass().getSimpleName();
			if (ocls.equals("Speck") || ocls.contains("HeroSprite")) {
				continue; // shimmer particles / the chrome-corner avatar
			}
			members.add(g);
		}
		for (int i = 0; i < members.size(); i++) {
			for (int j = i + 1; j < members.size(); j++) {
				Gizmo gi = members.get(i);
				Gizmo gj = members.get(j);
				if (!chainVisible(gi) || !chainVisible(gj)) {
					continue; // hidden tab pages overlap by construction
				}
				if (isKeyHintBadge(gi) || isKeyHintBadge(gj)) {
					continue; // the digit badge rides the button's corner
				}
				String icls = gi.getClass().getSimpleName();
				String jcls = gj.getClass().getSimpleName();
				if (icls.equals("CornerBadge") || jcls.equals("CornerBadge")) {
					continue; // the alchemy "*" marker rides the cell's corner
				}
				if (gi.getParent() == gj || gj.getParent() == gi) {
					continue;
				}
				IPlaceable a = (IPlaceable) gi;
				IPlaceable b = (IPlaceable) gj;
				if (contains(a, b) || contains(b, a)) {
					continue;
				}
				if (a.getX() < b.getX() + b.width() - NEG_EPS
						&& b.getX() < a.getX() + a.width() - NEG_EPS
						&& a.getY() < b.getY() + b.height() - NEG_EPS
						&& b.getY() < a.getY() + a.height() - NEG_EPS) {
					violations.add(nameOf(gi) + "+" + nameOf(gj) + " overlap @("
							+ fmt(a.getX()) + "," + fmt(a.getY()) + " " + fmt(a.width()) + "x" + fmt(a.height())
							+ ") vs (" + fmt(b.getX()) + "," + fmt(b.getY()) + " " + fmt(b.width()) + "x"
							+ fmt(b.height()) + ")");
				}
			}
		}
		for (Gizmo g : group.getMembersSnapshot()) {
			if (g instanceof Group && !(g instanceof ScrollPane)) {
				checkGroupOverlaps((Group) g, scrolled, violations, depth + 1);
			}
		}
	}

	// anonymous classes report an empty SimpleName - fall back to the binary
	// name (Enclosing$N), still identifiable in the report
	private static String nameOf(Gizmo g) {
		String n = g.getClass().getSimpleName();
		return n.isEmpty() ? g.getClass().getName() : n;
	}

	private static JSONObject textRecord(Text t, float x, float y, float w, float h, boolean scrolled) throws JSONException {
		JSONObject rec = new JSONObject();
		rec.put("text", snippet(t.text()));
		rec.put("lines", t.lines());
		rec.put("w", Math.round(w));
		rec.put("h", Math.round(h));
		rec.put("maxWidth", t.maxWidth());
		rec.put("x", Math.round(x));
		rec.put("y", Math.round(y));
		if (t instanceof SystemTextBase) {
			// the budget evidence (l10n site measured budgets): the unwrapped
			// width against the maxWidth the control granted, the key the text
			// came from, and a label scale below 1 = TextButton squeezed an
			// overlong label to fit
			rec.put("nat", round1(((SystemTextBase) t).naturalWidth()));
			String key = StringsManager.keyOf(t.text());
			if (key != null) {
				rec.put("key", key);
			}
			if (t.scale.x != 1f) {
				rec.put("sc", round1(t.scale.x));
			}
		}
		if (scrolled) {
			rec.put("scrolled", true);
		}
		return rec;
	}

	private static float round1(float v) {
		return (float) (Math.round(v * 10f) / 10.0);
	}

	// the visibility CHAIN: Visual.isVisible is a camera-bounds check that
	// ignores the chain (hidden tab pages' texts pass it)
	private static boolean chainVisible(Gizmo g) {
		for (Gizmo p = g; p != null; p = p.getParent()) {
			if (!p.getVisible()) {
				return false;
			}
		}
		return true;
	}

	private static boolean contains(IPlaceable outer, IPlaceable inner) {
		return outer.getX() <= inner.getX() + NEG_EPS && outer.getY() <= inner.getY() + NEG_EPS
				&& outer.getX() + outer.width() >= inner.getX() + inner.width() - NEG_EPS
				&& outer.getY() + outer.height() >= inner.getY() + inner.height() - NEG_EPS;
	}

	private static String snippet(String text) {
		String flat = text.replace('\n', ' ');
		return flat.length() > 80 ? flat.substring(0, 77) + "..." : flat;
	}

	private static String fmt(float v) {
		return String.format(java.util.Locale.ENGLISH, "%.1f", v);
	}
}
