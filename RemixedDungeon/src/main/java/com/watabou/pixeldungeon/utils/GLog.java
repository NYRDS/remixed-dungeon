package com.watabou.pixeldungeon.utils;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.nyrds.platform.storage.FileSystem;
import com.nyrds.platform.util.PUtil;
import com.nyrds.platform.util.StringsManager;
import com.nyrds.util.Util;
import com.watabou.utils.Signal;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;

@LuaInterface
public class GLog {

	private static final String RE_PD_LOG_FILE_LOG = "RePdLogFile.log";

	private static final String TAG = "GAME";

	public static final String POSITIVE		= "++ ";
	public static final String NEGATIVE		= "-- ";
	public static final String WARNING		= "** ";
	public static final String HIGHLIGHT	= "@@ ";

	public static final Signal<String> update = new Signal<>();
	
	// Queue to store recent log messages with timestamps
	private static final int MAX_LOG_MESSAGES = 100;
	private static Queue<TimedLogMessage> recentMessages = new LinkedList<>();
	private static volatile long lastCallTimestamp = 0;
	
	// Inner class to hold log messages with timestamps
	private static class TimedLogMessage {
		public final String message;
		public final long timestamp;
		
		public TimedLogMessage(String message) {
			this.message = message;
			this.timestamp = System.currentTimeMillis();
		}
	}

	private static FileWriter logWriter;
	private static boolean readonlySd = false;
	// bytes appended this session: the 1MB size check only ran on (re)open,
	// so a session-long error storm could grow the file unbounded
	private static long bytesWrittenThisSession = 0;

	public static boolean enabled = true;


	public static synchronized void toFile(String text, Object... args) {
		debug(text,args);

		if(readonlySd) {
			return;
		}

		if(logWriter==null || bytesWrittenThisSession > 1024*1024) {
			if(logWriter!=null) {
				try {
					logWriter.close();
				} catch (IOException e) {
					// fall through to the reopen below
				}
				logWriter = null;
			}
			File logFile = FileSystem.getExternalStorageFile(RE_PD_LOG_FILE_LOG);

			if(logFile.length() > 1024*1024) {
				try {
					logFile.delete();
					logFile.createNewFile();
				} catch (IOException e) {
					readonlySd = true;
					return;
				}
			}

			try {
				logWriter = new FileWriter(logFile,true);
				bytesWrittenThisSession = 0;
				toFile("log started %s !", GameLoop.version);
			} catch (Exception e) {
				readonlySd = true;
				return;
			}
		}

		Date today = Calendar.getInstance().getTime();

		if (args.length > 0) {
			text = Utils.format( text, args );
		}

		text = today + "\t" + text + "\n";

		try {
			logWriter.write(text);
			logWriter.flush();
			// count bytes, not chars: UTF-8 Cyrillic doubles the on-disk size,
			// char-counting let the file overshoot the 1MB cap by ~50%
			bytesWrittenThisSession += text.getBytes(StandardCharsets.UTF_8).length;
		} catch (IOException e) {
			readonlySd = true;
		}
	}

	private static void glog( String text, Object... args ) {
		if(!enabled) {
			return;
		}

		if (args.length > 0) {
			// caveman: a malformed l10n format (bare %1/%2 from Android-style
			// imports) thrown here aborted the whole update step - the world
			// never advanced past that actor (turn loop wedge). Log the raw
			// text instead of dying on the format.
			try {
				text = Utils.format( text, args );
			} catch (Exception e) {
				PUtil.slog(TAG, "format failed for \"" + text + "\": " + e.getMessage());
			}
		}

		if(text.isEmpty()) {
			return;
		}
		final String finalText = text;

		if(Util.isDebug()) {
			PUtil.slog(TAG, text);
		}

		// Add to recent messages queue
		synchronized(recentMessages) {
			recentMessages.offer(new TimedLogMessage(finalText));
			while (recentMessages.size() > MAX_LOG_MESSAGES) {
				recentMessages.poll();
			}
		}

		GameLoop.pushUiTask(() -> update.dispatch(finalText));
	}

	// bd cdpq: maybeId hashes the whole text against the string maps before
	// the enabled check - callers holding already-resolved text (Nlg.msg /
	// Utils.format(R.string...)) pay a guaranteed-miss full-string hash per
	// call and pollute missingStrings. raw() skips the lookup entirely.
	public static void raw( String text, Object... args ) {
		glog(text, args);
	}

	public static void i( String text, Object... args ) {
		if (!enabled) {
			return;
		}
		glog(StringsManager.maybeId(text), args);
	}

	public static void p( String text, Object... args ) {
		if (!enabled) {
			return;
		}
		glog( POSITIVE + StringsManager.maybeId(text), args );
	}

	public static void n( String text, Object... args ) {
		if (!enabled) {
			return;
		}
		glog( NEGATIVE + StringsManager.maybeId(text), args );
	}

	public static void w( String text, Object... args ) {
		if (!enabled) {
			return;
		}
		glog( WARNING + StringsManager.maybeId(text), args );
	}

	public static void h( String text, Object... args ) {
		if (!enabled) {
			return;
		}
		glog( HIGHLIGHT + StringsManager.maybeId(text), args );
	}

	public static void debug( String text, Object... args ) {
		if(Util.isDebug()) {
			if (args.length > 0) {
				text = Utils.format( text, args );
			}

			if(text.isEmpty()) {
				return;
			}

			PUtil.slog(TAG, text);
		}
	}
	
	/**
	 * Get recent log messages since the last call to this method
	 * @return Array of recent log messages
	 */
	public static String[] getRecentMessagesSinceLastCall() {
		long currentTimestamp = System.currentTimeMillis();
		List<String> messages = new ArrayList<>();
		
		synchronized(recentMessages) {
			for (TimedLogMessage timedMsg : recentMessages) {
				if (timedMsg.timestamp >= lastCallTimestamp) {
					messages.add(timedMsg.message);
				}
			}
		}
		
		lastCallTimestamp = currentTimestamp;
		return messages.toArray(new String[0]);
	}
	
	/**
	 * Get all recent log messages
	 * @return Array of recent log messages
	 */
	public static String[] getAllRecentMessages() {
		List<String> messages = new ArrayList<>();
		
		synchronized(recentMessages) {
			for (TimedLogMessage timedMsg : recentMessages) {
				messages.add(timedMsg.message);
			}
		}
		
		return messages.toArray(new String[0]);
	}
}
