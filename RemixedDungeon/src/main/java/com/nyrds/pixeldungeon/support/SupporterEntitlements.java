package com.nyrds.pixeldungeon.support;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.platform.EventCollector;
import org.json.JSONObject;

/**
 * The one startup call of the supporter entitlements (bd x44z follow-up):
 * both grants - Player ID and VK Play - are revalidated in a single request
 * instead of one per service. A lapsed Player ID binding, a renewal, a VK
 * Play refund all land here; nothing is shown to the player.
 *
 * An unreachable service keeps the current state: no false punishment for
 * being offline. The service is tools/server/rpd_entitlements_service.py.
 */
public class SupporterEntitlements {

	static final String[] HOSTS = {
			"https://ru.nyrds.net",
			"https://nyrds.net"
	};

	private static final int CONNECT_TIMEOUT_MS = 5000;
	private static final int READ_TIMEOUT_MS = 10000;

	private static volatile boolean checking;

	public static synchronized void revalidate() {
	final long startedAt = System.currentTimeMillis();
		if (checking) {
			return;
		}
		checking = true;

		// a VK Play entitlement without a token can never verify: drop it here
		boolean vkAsked = GamePreferences.vkPlayNoAds();
		if (vkAsked && GamePreferences.vkPlayToken().isEmpty()) {
			VKPlayEntitlements.clear();
			vkAsked = false;
		}
		final boolean askVk = vkAsked;

		GameLoop.execute(() -> {
			try {
				JSONObject body = new JSONObject()
						.put("code", PlayerIdEntitlements.deviceCode())
						.put("playerid", GamePreferences.playerIdToken())
						.put("vkplay", askVk ? GamePreferences.vkPlayToken() : "");
				JSONObject resp = PlayerIdEntitlements.postToAnyHost("/rpd/entitlements/revalidate", body);
				if (resp == null || !resp.optBoolean("ok")) {
					EventCollector.logEvent("supporter_revalidate", "no_answer", resp == null ? "null" : resp.optString("error"));
					return;
				}
					EventCollector.logEvent("supporter_revalidate", "ok", "vk=" + (askVk ? 1 : 0) + " ms=" + (System.currentTimeMillis() - startedAt));
				applyPlayerId(resp.optJSONObject("playerid"));
				if (askVk) {
					applyVkPlay(resp.optJSONObject("vkplay"));
				}
			} catch (Exception e) {
				EventCollector.logException(e, "SupporterEntitlements.revalidate");
					EventCollector.logEvent("supporter_revalidate", "exception", e.getClass().getSimpleName());
			} finally {
				checking = false;
			}
		});
	}

	private static void applyPlayerId(JSONObject playerid) {
		if (playerid == null) {
			return;
		}
		if (!playerid.optBoolean("ok")) {
			PlayerIdEntitlements.clear();
			return;
		}
		int level = playerid.optInt("level", 0);
		boolean permanent = playerid.optBoolean("permanent", false);
		String token = playerid.optString("token", "");
		if (level > 0) {
			// a token is present only when a new one was minted (first binding,
			// lapse -> permanent upgrade); otherwise the stored one stays
			PlayerIdEntitlements.apply(token.isEmpty() ? GamePreferences.playerIdToken() : token,
					level, permanent);
		}
	}

	private static void applyVkPlay(JSONObject vkplay) {
		if (vkplay == null || vkplay.optBoolean("ok")
				|| "vkplay_unreachable".equals(vkplay.optString("error"))) {
			return;
		}
		VKPlayEntitlements.clear();
	}
}
