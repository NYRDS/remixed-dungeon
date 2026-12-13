package com.watabou.noosa;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * Ad providers double-fire returnToWork (reward earned + dismissed; Appodeal
 * finished+closed+clicked). AdsUtilsCommon wraps callbacks in ReturnOnlyOnce so
 * exactly one return reaches the game per show.
 */
public class ReturnOnlyOnceTest {

	private static class RecordingPoint implements InterstitialPoint {
		final List<Boolean> results = new ArrayList<>();

		@Override
		public void returnToWork(boolean result) {
			results.add(result);
		}
	}

	@Test
	public void firstCallPassesThrough() {
		RecordingPoint target = new RecordingPoint();
		ReturnOnlyOnce guarded = new ReturnOnlyOnce(target);

		guarded.returnToWork(true);

		assertEquals(1, target.results.size());
		assertTrue(target.results.get(0));
	}

	@Test
	public void duplicateReturnsAreSwallowed() {
		RecordingPoint target = new RecordingPoint();
		ReturnOnlyOnce guarded = new ReturnOnlyOnce(target);

		guarded.returnToWork(true);
		guarded.returnToWork(false);
		guarded.returnToWork(true);

		// earned=true wins: the later dismiss(false) must not clobber the reward
		assertEquals(1, target.results.size());
		assertTrue(target.results.get(0));
	}
}
