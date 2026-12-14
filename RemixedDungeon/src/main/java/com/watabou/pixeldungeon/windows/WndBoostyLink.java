package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.support.BoostyEntitlements;
import com.nyrds.platform.app.Input;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.Icons;
import com.watabou.pixeldungeon.ui.SystemRedButton;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.windows.WndTitledMessage;

/**
 * Boosty supporter code entry (bd remixed-dungeon-c90q). Reachable from the
 * settings window on every android flavor - fdroid has no IAP, so Boosty is
 * its only supporter path. The desktop text dialog is a stub, so desktop
 * builds get an informational window only for now.
 */
public class WndBoostyLink extends WndTitledMessage implements BoostyEntitlements.StatusListener {

	private static final int CODE_POLL_TOTAL_MS = 4 * 60 * 1000;

	private SystemRedButton button;
	private Text statusText;
	private boolean waitingForCode;

	public WndBoostyLink() {
		super(Icons.get(Icons.SUPPORT),
				StringsManager.getVar(R.string.BoostyLink_title),
				StringsManager.getVar(R.string.BoostyLink_desc));

		if (BoostyEntitlements.hasEntitlement()) {
			setText(String.format(StringsManager.getVar(R.string.BoostyLink_linked),
					BoostyEntitlements.expiryDate()));
			return;
		}

		float pos = text.getY() + text.height() + GAP;

		statusText = PixelScene.createMultiline(StringsManager.getVar(R.string.BoostyLink_idle),
				GuiProperties.regularFontSize());
		statusText.maxWidth(width);
		statusText.setX(text.getX());
		statusText.setY(pos);
		add(statusText);
		pos += statusText.height() + GAP;

		if (Utils.isAndroid()) {
			button = new SystemRedButton(StringsManager.getVar(R.string.BoostyLink_enter)) {
				@Override
				protected void onClick() {
					enable(false);
					askForCode();
				}
			};
			button.setRect(0, pos, width, BUTTON_HEIGHT);
			add(button);
			pos += button.height();
		}

		resize(width, (int) pos + GAP);
	}

	/**
	 * The platform text dialog is fire-and-forget: show it, then poll
	 * Input.getInputString() from a background thread until the player
	 * confirms (or give up after CODE_POLL_TOTAL_MS).
	 */
	private void askForCode() {
		waitingForCode = true;
		onStatus(StringsManager.getVar(R.string.BoostyLink_inputHint));
		Input.showInputDialog(StringsManager.getVar(R.string.BoostyLink_title),
				StringsManager.getVar(R.string.BoostyLink_inputHint), "");

		GameLoop.execute(() -> {
			String code = "";
			long deadline = System.currentTimeMillis() + CODE_POLL_TOTAL_MS;
			try {
				while (System.currentTimeMillis() < deadline) {
					Thread.sleep(500);
					code = Input.getInputString();
					if (!code.isEmpty()) {
						break;
					}
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}

			final String finalCode = code.trim();
			GameLoop.pushUiTask(() -> {
				waitingForCode = false;
				if (finalCode.isEmpty()) {
					if (button != null) {
						button.enable(true);
					}
					onStatus(StringsManager.getVar(R.string.BoostyLink_idle));
				} else {
					BoostyEntitlements.redeem(finalCode, WndBoostyLink.this);
				}
			});
		});
	}

	@Override
	public void onStatus(String message) {
		if (statusText == null) {
			return;
		}
		statusText.text(message);
		float pos = statusText.getY() + statusText.height() + GAP;
		if (button != null) {
			button.setRect(0, pos, width, BUTTON_HEIGHT);
			button.enable(!waitingForCode && !message.equals(StringsManager.getVar(R.string.BoostyLink_inputHint)));
			pos += button.height();
		}
		resize(width, (int) pos + GAP);
	}
}
