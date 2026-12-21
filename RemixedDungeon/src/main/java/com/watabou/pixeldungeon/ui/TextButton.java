package com.watabou.pixeldungeon.ui;

import com.nyrds.LuaInterface;
import com.nyrds.platform.audio.Sample;
import com.watabou.noosa.Image;
import com.watabou.noosa.NinePatch;
import com.watabou.noosa.Text;
import com.watabou.noosa.ui.Button;
import com.watabou.pixeldungeon.Assets;

import java.util.ArrayList;
import java.util.List;

public class TextButton extends Button {
	// the floor of the widest-word squeeze (TextButton.layout); a word that
	// still does not fit at this size wraps mid-word after all
	private static final float MIN_LABEL_SCALE = 0.7f;

	public NinePatch bg;
	protected Text text;
	protected Image icon;
	
	public TextButton( String label ) {
		super();
		text.text( label );
	}

	// horizontal room the label must leave free inside the button (the
	// width-8 default); widgets with a right-side icon override this
	protected float labelMaxWidthPadding() {
		return 8;
	}

	// the current label split into words, each width at scale 1 (measured
	// with the button's own text object, so the label's real font is used);
	// wordStartsParagraph[i] marks the first word after a newline.
	// layout runs every frame, the measurement only repeats when the label changes
	private String measuredLabel;
	private String[] words = new String[0];
	private float[] wordWidths = new float[0];
	private boolean[] wordStartsParagraph = new boolean[0];

	// the label fit of the last layout: repeated only when the label or its
	// cell width changes
	private String fittedLabel;
	private int fittedWidth;
	// set by enable(false): the chrome dims together with the label
	private boolean dimmed;

	private void measureLabel() {
		String label = text.text();
		if (label == measuredLabel) {
			return;
		}
		measuredLabel = label;
		words = new String[0];
		wordWidths = new float[0];
		wordStartsParagraph = new boolean[0];
		if (label == null || label.trim().isEmpty()) {
			return;
		}
		// the wide maxWidth keeps the probes on one line, the scale 1
		// measurement survives a squeezed previous layout
		text.setScaleXY(1, 1);
		text.maxWidth(1000);
		List<String> texts = new ArrayList<>();
		List<Float> widths = new ArrayList<>();
		List<Boolean> starts = new ArrayList<>();
		for (String paragraph : label.trim().split("\n")) {
			boolean first = true;
			for (String word : paragraph.trim().split("\\s+")) {
				if (!word.isEmpty()) {
					text.text(word);
					texts.add(word);
					widths.add(text.width());
					starts.add(first);
					first = false;
				}
			}
		}
		text.text(label);
		words = texts.toArray(new String[0]);
		wordWidths = new float[widths.size()];
		for (int i = 0; i < wordWidths.length; i++) {
			wordWidths[i] = widths.get(i);
		}
		wordStartsParagraph = new boolean[starts.size()];
		for (int i = 0; i < wordStartsParagraph.length; i++) {
			wordStartsParagraph[i] = starts.get(i);
		}
	}

	// the line count of a clean word wrap of the label into the budget (px
	// at scale 1) - the reference the real wrap is checked against
	// scripts whose text wraps between any two characters: a wide run of
	// them is an ordinary wrap, not a word to squeeze
	private static boolean charWrappable(String word) {
		for (int i = 0; i < word.length(); ) {
			int cp = word.codePointAt(i);
			i += Character.charCount(cp);
			if ((cp >= 0x2E80 && cp <= 0x9FFF)      // CJK radicals, kana, Han
					|| (cp >= 0xA960 && cp <= 0xD7FF) // Hangul jamo, Hangul syllables
					|| (cp >= 0xF900 && cp <= 0xFAFF) // CJK compatibility ideographs
					|| cp >= 0x20000                  // CJK extensions B..
					|| (cp >= 0x0E00 && cp <= 0x0E7F) // Thai
					|| (cp >= 0x0E81 && cp <= 0x0EFF) // Lao
					|| (cp >= 0x1780 && cp <= 0x17FF) // Khmer
					|| (cp >= 0x1000 && cp <= 0x109F) // Myanmar
					|| (cp >= 0x3100 && cp <= 0x312F)) { // Bopomofo
				return true;
			}
		}
		return false;
	}

	private int cleanWrapLines(float budget) {
		if (words.length == 0) {
			return 1;
		}
		int count = 1;
		float line = 0;
		for (int i = 0; i < words.length; i++) {
			// the tolerance: a squeezed word's budget IS its own width, up to float error
			if (i > 0 && (wordStartsParagraph[i] || (line > 0 && line + wordWidths[i] > budget + 0.01f))) {
				count++;
				line = 0;
			}
			line += wordWidths[i];
		}
		return count;
	}

	// gives the label its wrap width and its scale. A word wider than the
	// label cell has no wrap to save it - the engine breaks it mid-word
	// ("ВЫЛОЖ/ИТЬ", "Автосохран/ение"). Squeeze the whole label until the
	// widest word fits instead (floor: MIN_LABEL_SCALE, a still wider word
	// breaks after all). Char-wrappable scripts are left to the engine.
	private void fitLabel(int labelWidth) {
		String label = text.text();
		if (label == fittedLabel && labelWidth == fittedWidth) {
			return;
		}
		fittedLabel = label;
		fittedWidth = labelWidth;

		measureLabel();
		float widest = 0;
		String widestText = "";
		for (int i = 0; i < words.length; i++) {
			if (wordWidths[i] > widest) {
				widest = wordWidths[i];
				widestText = words[i];
			}
		}
		if (widest <= labelWidth || charWrappable(widestText)) {
			text.setScaleXY(1, 1);
			text.maxWidth(labelWidth);
			return;
		}

		float scale = Math.max(MIN_LABEL_SCALE, labelWidth / widest);
		text.setScaleXY(scale, scale);
		text.maxWidth(labelWidth);
		// the platforms disagree on whether the wrap budget is in scaled or
		// unscaled px: android divides maxWidth by the scale, desktop and
		// html do not. A wrap that needed more lines than the clean one
		// broke a word - hand it the unscaled budget
		int clean = cleanWrapLines(labelWidth / scale);
		text.width(); // lines() alone reads the previous measurement (Text.clean runs in width/height)
		if (text.lines() > clean) {
			text.maxWidth((int) Math.ceil(labelWidth / scale) + 1);
		}
	}

	// debug: the label fit state
	@LuaInterface
	public String debugFit() {
		StringBuilder sb = new StringBuilder(text.text()).append(" w=").append(width)
				.append(" scale=").append(text.scale.x).append(" lines=").append(text.lines())
				.append(" maxWidth=").append(text.maxWidth()).append(" tw=").append(text.width());
		for (int i = 0; i < words.length; i++) {
			sb.append(' ').append(words[i]).append(':').append(wordWidths[i]);
		}
		return sb.toString();
	}

	@Override
    public void layout() {
		super.layout();

		// clamp the label to the button and squeeze it into the cell when a
		// wrap is not enough (long locales used to spill across the window);
		// fitting labels keep scale 1 and render as before
		float scale = text.scale.x;
		if (width > labelMaxWidthPadding()) {
			fitLabel((int) (width - labelMaxWidthPadding()));
			scale = text.scale.x;
		}
		float th = text.height();
		if (height > 4 && th > height - 2) {
			scale = Math.min(scale, (height - 2) / th);
		}
		if (scale != text.scale.x || scale != text.scale.y) {
			text.setScaleXY(scale, scale);
		}

		bg.setX(x);
		bg.setY(y);
		bg.size( width, height );
		// re-applied here: lookUp()'s bg.resetColor() would restore the
		// chrome of a disabled button
		if (dimmed) {
			bg.alpha( 0.45f );
		}


		if (icon != null) {
			// center the icon+label GROUP: the old text-centering-then-icon-at-
			// textX-iconW pushed the avatar out of the window with long labels
			// (ru difficulty picker emblem landed at x=-3)
			float group = icon.width() + 2 + text.width();
			float gx = x + Math.max(0, (width - group) / 2);
			icon.setX(gx);
			icon.setY(y + (height - icon.height()) / 2);
			text.setX(gx + icon.width() + 2);
			text.setY(y + (int) (height - text.height()) / 2);
		} else {
			text.setX(x + (int) (width - text.width()) / 2);
			text.setY(y + (int) (height - text.height()) / 2);
		}
	}

	@Override
	protected void lookDown() {
		bg.brightness( 1.2f );
	}

	@Override
	protected void lookUp() {
		bg.resetColor();
	}

	@Override
	protected void onTouchDown() {
		Sample.INSTANCE.play( Assets.SND_CLICK );
	}

	// a disabled button dims as a whole: the label alone at 0.3 left dark
	// red text on the untouched red chrome, close to unreadable (bd 6jxr)
	public void enable( boolean value ) {
		setActive(value);
		dimmed = !value;
		if (text != null) {
			text.alpha( value ? 1.0f : 0.6f );
		}
		layout();
	}
	
	public void text( String value ) {
		text.text( value );
		layout();
	}
	
	public void icon( Image icon ) {
		if (this.icon != null) {
			remove( this.icon );
		}
		this.icon = icon;
		if (this.icon != null) {
			add( this.icon );
			layout();
		}
	}

	public void autoSize() {
		setSize(reqWidth(), reqHeight() );
	}

	// the layout clamps the label to width - labelMaxWidthPadding(): budget
	// that room here so an auto-sized button never wraps its own label
	public float reqWidth() {
		return text.width() + labelMaxWidthPadding() + 1;
	}
	
	public float reqHeight() {
		return text.height() + 4;
	}
}
