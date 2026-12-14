package com.nyrds.pixeldungeon.support;

import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.pixeldungeon.game.GamePreferences;
import com.nyrds.pixeldungeon.ml.R;
import com.nyrds.platform.EventCollector;
import com.nyrds.platform.game.Game;
import com.nyrds.platform.network.HttpConnectionFactory;
import com.nyrds.platform.util.StringsManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import org.jetbrains.annotations.Nullable;
import org.json.JSONObject;

/**
 * Boosty subscriber entitlement (bd remixed-dungeon-c90q, option A):
 * an active boosty.to/nyrds subscription grants the matching donation level
 * (and thus ad-free + class unlocks) only while it is active - full-mirror
 * lapse, see docs/gameplay_design_decisions.md 2026-11-22.
 *
 * Stateless server flow (tools/server/rpd_boosty_service.py): the player
 * subscribes, receives a personal code in Boosty messages, redeems it here;
 * the minted token expires at the subscription charge date and is
 * re-validated against the server at every startup (revalidate), so a lapse
 * or tier change reverts the perks.
 */
public class BoostyEntitlements {

	private static final String[] HOSTS = {
			"https://ru.nyrds.net",
			"https://nyrds.net"
	};

	private static final int CONNECT_TIMEOUT_MS = 5000;
	private static final int READ_TIMEOUT_MS = 10000;

	private static volatile boolean redeeming;

	public interface StatusListener {
		void onStatus(String message);
	}

	public static boolean hasEntitlement() {
		return GamePreferences.boostyLevel() > 0;
	}

	/** Token shape v1.b{sub_id}.{exp}.{sig} - same 4-part parse as VK Play. */
	public static String expiryDate() {
		String token = GamePreferences.boostyToken();
		String[] parts = token.split("\\.");
		if (parts.length != 4 || !parts[2].matches("\\d+")) {
			return "";
		}
		try {
			Date d = new Date(Long.parseLong(parts[2]) * 1000L);
			return new SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(d);
		} catch (Exception e) {
			return "";
		}
	}

	@Nullable
	private static String pickHost() {
		for (String host : HOSTS) {
			try {
				JSONObject ping = httpGetJson(host + "/rpd/boosty/ping", CONNECT_TIMEOUT_MS);
				if (ping.optBoolean("ok")) {
					return host;
				}
			} catch (Exception ignored) {
			}
		}
		return null;
	}

	/**
	 * Redeem a Boosty personal code: server checks it against the active
	 * subscriber snapshot and enforces a 3-device cap per code.
	 */
	public static synchronized void redeem(final String code, final StatusListener listener) {
		if (redeeming) {
			return;
		}
		redeeming = true;

		GameLoop.execute(() -> {
			try {
				String host = pickHost();
				if (host == null) {
					notify(listener, StringsManager.getVar(R.string.BoostyLink_noConnection));
					return;
				}

				JSONObject resp = httpPostJson(host + "/rpd/boosty/redeem",
						new JSONObject()
								.put("code", code.trim())
								.put("device", GamePreferences.boostyDevice()));
				if (resp == null) {
					notify(listener, StringsManager.getVar(R.string.BoostyLink_noConnection));
					return;
				}
				if (!resp.optBoolean("ok")) {
					if ("device_cap".equals(resp.optString("error"))) {
						notify(listener, StringsManager.getVar(R.string.BoostyLink_deviceCap));
					} else {
						notify(listener, StringsManager.getVar(R.string.BoostyLink_badCode));
					}
					return;
				}

				String token = resp.optString("token");
				int level = resp.optInt("level", 0);
				if (token.isEmpty() || level <= 0) {
					notify(listener, StringsManager.getVar(R.string.BoostyLink_failed));
					return;
				}

				apply(token, level);
				notify(listener, String.format(StringsManager.getVar(R.string.BoostyLink_done),
						expiryDate()));
			} catch (Exception e) {
				EventCollector.logException(e, "BoostyEntitlements.redeem");
				notify(listener, StringsManager.getVar(R.string.BoostyLink_failed));
			} finally {
				redeeming = false;
			}
		});
	}

	private static void apply(String token, int level) {
		GamePreferences.boostyToken(token);
		GamePreferences.boostyLevel(level);
		GameLoop.pushUiTask(Game::syncAdsState);
	}

	/**
	 * Startup re-validation: keeps the perks only if the token is still valid
	 * and the subscription is still active in the server snapshot (lapse,
	 * tier change). Unreachable service keeps the current state - no false
	 * punishment for being offline.
	 */
	public static void revalidate() {
		if (!hasEntitlement()) {
			return;
		}
		final String token = GamePreferences.boostyToken();
		if (token.isEmpty()) {
			GamePreferences.boostyLevel(0);
			return;
		}
		GameLoop.execute(() -> {
			try {
				JSONObject verify = null;
				for (String host : HOSTS) {
					try {
						verify = httpPostJson(host + "/rpd/boosty/verify",
								new JSONObject().put("token", token));
						if (verify != null) {
							break;
						}
					} catch (Exception ignored) {
					}
				}
				if (verify == null) {
					return;
				}
				if (verify.optBoolean("ok")) {
					int level = verify.optInt("level", GamePreferences.boostyLevel());
					if (level != GamePreferences.boostyLevel()) {
						apply(token, level);
					}
				} else {
					GamePreferences.boostyToken("");
					GamePreferences.boostyLevel(0);
					GameLoop.pushUiTask(Game::syncAdsState);
				}
			} catch (Exception ignored) {
			}
		});
	}

	private static void notify(final StatusListener listener, final String message) {
		if (listener == null) {
			return;
		}
		GameLoop.pushUiTask(() -> listener.onStatus(message));
	}

	@Nullable
	private static JSONObject httpGetJson(String url, int connectTimeout) throws Exception {
		HttpURLConnection conn = HttpConnectionFactory.create(new URL(url));
		conn.setConnectTimeout(connectTimeout);
		conn.setReadTimeout(READ_TIMEOUT_MS);
		try {
			return new JSONObject(readAll(conn.getInputStream()));
		} finally {
			conn.disconnect();
		}
	}

	@Nullable
	private static JSONObject httpPostJson(String url, JSONObject body) throws Exception {
		HttpURLConnection conn = HttpConnectionFactory.create(new URL(url));
		conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
		conn.setReadTimeout(READ_TIMEOUT_MS);
		conn.setRequestMethod("POST");
		conn.setRequestProperty("Content-Type", "application/json");
		conn.setDoOutput(true);
		try {
			byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
			conn.setFixedLengthStreamingMode(payload.length);
			try (OutputStream os = conn.getOutputStream()) {
				os.write(payload);
			}
			// the service answers rejections (403 bad_code / device_cap) with a
			// JSON body on the error stream - read it, the code decides the message
			InputStream in = conn.getResponseCode() < 400
					? conn.getInputStream() : conn.getErrorStream();
			return new JSONObject(readAll(in));
		} finally {
			conn.disconnect();
		}
	}

	private static String readAll(InputStream in) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buf = new byte[4096];
		int n;
		while ((n = in.read(buf)) > 0) {
			out.write(buf, 0, n);
		}
		in.close();
		return out.toString("UTF-8");
	}
}
