package com.nyrds.pixeldungeon.support;

import com.nyrds.platform.network.HttpConnectionFactory;
import org.jetbrains.annotations.Nullable;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Bits shared by the entitlement flows (VK Play link, Player ID, the startup
 * revalidate): the host pair, HTTP plumbing and the entitlement-token expiry
 * shape (v1.b{sub_id}.{exp}.{sig} - the 4-part parse all tokens share).
 */
public final class EntitlementSupport {

	static final String[] HOSTS = {
			"https://ru.nyrds.net",
			"https://nyrds.net"
	};

	static final int CONNECT_TIMEOUT_MS = 5000;
	static final int READ_TIMEOUT_MS = 10000;

	private EntitlementSupport() {
	}

	/** Formats the exp claim of a 4-part token as dd.MM.yyyy; "" when absent. */
	static String tokenExpiry(String token) {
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

	/** One POST to the first host that answers; null when none does. */
	static JSONObject postToAnyHost(String path, JSONObject body) {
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

	@Nullable
	static JSONObject httpPostJson(String url, JSONObject body) throws Exception {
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

	static String readAll(InputStream in) throws Exception {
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
