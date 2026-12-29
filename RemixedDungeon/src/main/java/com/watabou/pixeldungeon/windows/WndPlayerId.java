package com.watabou.pixeldungeon.windows;

import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.pixeldungeon.support.PlayerIdEntitlements;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.GuiProperties;
import com.watabou.noosa.Text;
import com.watabou.pixeldungeon.scenes.PixelScene;
import com.watabou.pixeldungeon.ui.Icons;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.pixeldungeon.ui.SystemRedButton;
import com.watabou.pixeldungeon.windows.WndTitledMessage;

/**
 * Player ID window (bd remixed-dungeon-c90q, neutral-named for store-review
 * safety: no platform brand, no URLs anywhere in this surface). Reachable
 * from the settings window on every android flavor - fdroid has no IAP, so
 * this is its only supporter path. The player sends the shown code in a
 * message to the author on their subscription platform; Check asks the
 * service whether the binding has landed.
 */
public class WndPlayerId extends WndTitledMessage implements PlayerIdEntitlements.StatusListener {

	private SystemRedButton checkButton;
	private Text statusText;
	private Text codeText;

	public WndPlayerId() {
		super(Icons.get(Icons.SUPPORT),
				StringsManager.getVar(R.string.PlayerId_title),
				StringsManager.getVar(R.string.PlayerId_desc));

		if (PlayerIdEntitlements.hasEntitlement()) {
			setText(GamePreferences.playerIdPermanent()
					? StringsManager.getVar(R.string.PlayerId_linkedPermanent)
					: Utils.format(StringsManager.getVar(R.string.PlayerId_linked),
					PlayerIdEntitlements.expiryDate()));
			return;
		}

		float pos = text.getY() + text.height() + GAP;

		codeText = PixelScene.createMultiline(PlayerIdEntitlements.deviceCode(),
				GuiProperties.titleFontSize());
		codeText.maxWidth(width);
		codeText.setX(text.getX());
		codeText.setY(pos);
		add(codeText);
		pos += codeText.height() + GAP;

		float halfWidth = (width - GAP) / 2;

		SystemRedButton copyButton = new SystemRedButton(StringsManager.getVar(R.string.PlayerId_copy)) {
			@Override
			protected void onClick() {
				Game.copyToClipboard(StringsManager.getVar(R.string.PlayerId_title),
						PlayerIdEntitlements.deviceCode());
				EventCollector.logEvent("PlayerIdCopy");
				onStatus(StringsManager.getVar(R.string.PlayerId_copied));
			}
		};
		copyButton.setRect(0, pos, halfWidth, BUTTON_HEIGHT);
		add(copyButton);

		checkButton = new SystemRedButton(StringsManager.getVar(R.string.PlayerId_check)) {
			@Override
			protected void onClick() {
				// a check already in flight reports to the other window, not this one
				enable(PlayerIdEntitlements.check(WndPlayerId.this));
			}
		};
		checkButton.setRect(halfWidth + GAP, pos, halfWidth, BUTTON_HEIGHT);
		add(checkButton);
		pos += checkButton.height() + GAP;

		statusText = PixelScene.createMultiline(StringsManager.getVar(R.string.PlayerId_idle),
				GuiProperties.regularFontSize());
		statusText.maxWidth(width);
		statusText.setX(text.getX());
		statusText.setY(pos);
		add(statusText);
		pos += statusText.height();

		resize(width, (int) pos + GAP);
	}

	@Override
	public void onStatus(String message) {
		if (statusText == null) {
			return;
		}
		statusText.text(message);
		resize(width, (int) (statusText.getY() + statusText.height() + GAP));
		if (checkButton != null) {
			checkButton.enable(true);
		}
	}
}
