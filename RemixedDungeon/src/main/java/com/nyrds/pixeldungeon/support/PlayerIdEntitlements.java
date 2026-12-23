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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import org.jetbrains.annotations.Nullable;
import org.json.JSONObject;

/**
 * Player ID entitlement (bd remixed-dungeon-c90q): a supporter subscription on
 * the author's page grants the matching donation level (and thus ad-free +
 * class unlocks) only while it is active - full-mirror lapse, see
 * docs/gameplay_design_decisions.md 2026-11-22.
 *
 * DM-inbound binding flow (tools/server/rpd_playerid_service.py): the player
 * shows the code below, sends it in a message to the author on the platform
 * they subscribed on; the service reads its inbox, binds the code to the
	 * active subscriber and mints a token that expires at the subscription charge
	 * date. After two full paid months without a refund the service flags the
	 * level as permanent: the token then outlives the subscription. Every
	 * startup revalidates the token and silently re-checks the code,
 * so a renewal (or a first binding) picks itself up without any player action.
 */
public class PlayerIdEntitlements {

	private static final String[] HOSTS = {
			"https://ru.nyrds.net",
			"https://nyrds.net"
	};

	private static final int CONNECT_TIMEOUT_MS = 5000;
	private static final int READ_TIMEOUT_MS = 10000;

	private static volatile boolean checking;

	public interface StatusListener {
		void onStatus(String message);
	}

	public static boolean hasEntitlement() {
		return GamePreferences.playerIdLevel() > 0;
	}

	/** Token shape v1.b{sub_id}.{exp}.{sig} - same 4-part parse as VK Play. */
	public static String expiryDate() {
		String token = GamePreferences.playerIdToken();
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

	private static final char[] BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();

	private static String base32(byte[] bytes) {
		StringBuilder out = new StringBuilder();
		int buffer = 0;
		int bits = 0;
		for (byte b : bytes) {
			buffer = (buffer << 8) | (b & 0xff);
			bits += 8;
			while (bits >= 5) {
				out.append(BASE32[(buffer >>> (bits - 5)) & 31]);
				bits -= 5;
			}
		}
		return out.toString();
	}

	/**
	 * The code the player sends to the author: a stable per-install handle
	 * derived from the device UUID (50 bits, collision-improbable). The code
	 * alone grants nothing - it only becomes a binding when a message from an
	 * active subscriber carries it.
	 */
	public static String deviceCode() {
		try {
			UUID uuid = UUID.fromString(GamePreferences.playerIdDevice());
			byte[] bytes = ByteBuffer.allocate(16)
					.putLong(uuid.getMostSignificantBits())
					.putLong(uuid.getLeastSignificantBits()).array();
			String core = base32(bytes).substring(0, 10);
			return "RPD-" + core.substring(0, 5) + "-" + core.substring(5, 10);
		} catch (IllegalArgumentException e) {
			EventCollector.logException(e, "PlayerId.deviceCode");
			return "";
		}
	}

	@Nullable
	private static JSONObject postToAnyHost(String path, JSONObject body) throws Exception {
		for (String host : HOSTS) {
			try {
				JSONObject resp = httpPostJson(host + path, body);
				if (resp != null) {
					return resp;
				}
			} catch (Exception ignored) {
			}
		}
		return null;
	}

	private static void apply(String token, int level, boolean permanent) {
		GamePreferences.playerIdToken(token);
		GamePreferences.playerIdLevel(level);
		GamePreferences.playerIdPermanent(permanent);
		GameLoop.pushUiTask(Game::syncAdsState);
	}

	/**
	 * Ask the service whether this device's code has been bound by an inbound
	 * message from an active subscriber. Minted token expires at the
	 * subscription charge date, unless the service reports the level permanent.
	 */
	public static synchronized void check(final StatusListener listener) {
		if (checking) {
			return;
		}
		checking = true;

		GameLoop.execute(() -> {
			try {
				JSONObject resp = postToAnyHost("/rpd/playerid/check",
						new JSONObject().put("id", deviceCode()));
				if (resp == null) {
					notify(listener, StringsManager.getVar(R.string.PlayerId_noConnection));
					return;
				}
				if (!resp.optBoolean("ok")) {
					if ("bind_cap".equals(resp.optString("error"))) {
						notify(listener, StringsManager.getVar(R.string.PlayerId_bindCap));
					} else {
						notify(listener, StringsManager.getVar(R.string.PlayerId_noBinding));
					}
					return;
				}

				String token = resp.optString("token");
				int level = resp.optInt("level", 0);
				if (token.isEmpty() || level <= 0) {
					notify(listener, StringsManager.getVar(R.string.PlayerId_failed));
					return;
				}

				boolean permanent = resp.optBoolean("permanent", false);
				apply(token, level, permanent);
				notify(listener, permanent
						? StringsManager.getVar(R.string.PlayerId_donePermanent)
						: String.format(StringsManager.getVar(R.string.PlayerId_done),
						expiryDate()));
			} catch (Exception e) {
				EventCollector.logException(e, "PlayerIdEntitlements.check");
				notify(listener, StringsManager.getVar(R.string.PlayerId_failed));
			} finally {
				checking = false;
			}
		});
	}

	/**
	 * Startup re-validation: keeps the perks only if the token is still valid
	 * and the subscription is still active in the server snapshot (lapse,
	 * tier change). An expired token falls back to a silent code re-check, so
	 * a renewed subscription re-mints without any player action. Unreachable
	 * service keeps the current state - no false punishment for being offline.
	 */
	public static void revalidate() {
		final String token = GamePreferences.playerIdToken();
		if (token.isEmpty()) {
			GamePreferences.playerIdLevel(0);
			silentCheck();
			return;
		}
		GameLoop.execute(() -> {
			try {
				JSONObject verify = postToAnyHost("/rpd/playerid/verify",
						new JSONObject().put("token", token));
				if (verify == null) {
					return;
				}
				if (verify.optBoolean("ok")) {
					int level = verify.optInt("level", GamePreferences.playerIdLevel());
					boolean permanent = verify.optBoolean("permanent", false);
					if (level != GamePreferences.playerIdLevel()
							|| permanent != GamePreferences.playerIdPermanent()) {
						apply(token, level, permanent);
					}
				} else {
					GamePreferences.playerIdToken("");
					GamePreferences.playerIdLevel(0);
					GamePreferences.playerIdPermanent(false);
					GameLoop.pushUiTask(Game::syncAdsState);
					silentCheck();
				}
			} catch (Exception ignored) {
			}
		});
	}

	/** No dialog, no state change on failure - the window's Check button
	 * is the loud path; this one only recovers renewals and first bindings. */
	private static void silentCheck() {
		GameLoop.execute(() -> {
			try {
				JSONObject resp = postToAnyHost("/rpd/playerid/check",
						new JSONObject().put("id", deviceCode()));
				if (resp != null && resp.optBoolean("ok")) {
					String token = resp.optString("token");
					int level = resp.optInt("level", 0);
					if (!token.isEmpty() && level > 0) {
						apply(token, level, resp.optBoolean("permanent", false));
					}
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
			// the service answers rejections (403 no_binding / bind_cap) with a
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
