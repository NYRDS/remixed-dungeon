package com.watabou.utils;

import java.util.Collection;
import org.jetbrains.annotations.NotNull;

/**
 * Unseeded randomness for things that only move pixels: particles, emitters,
 * camera shake, sprite quirks, title scene props. Same API as {@link Random}.
 *
 * Visual code must never call {@link Random} - it runs inside the game-logic
 * scope, and its draws are driven by frame time and camera visibility, so they
 * would advance the seeded game stream by a different amount on every device.
 */
public class RandomVisual {

	// thread-safe: render, logic step and loader threads all spawn effects
	private static final java.util.Random rng = new java.util.Random();

	private static double nextDouble() {
		return rng.nextDouble();
	}

	private static int nextInt(int bound) {
		return rng.nextInt(bound);
	}

	public static float Float( float min, float max ) {
		return (float)(min + nextDouble() * (max - min));
	}

	public static float Float( float max ) {
		return (float)(nextDouble() * max);
	}

	public static float Float() {
		return (float)nextDouble();
	}

	public static int Int( int max ) {
		return max > 0 ? nextInt(max) : 0;
	}

	public static int Int( int min, int max ) {
		return min + Int( max - min );
	}

	public static int IntRange( int min, int max ) {
		return min + Int( max - min + 1 );
	}

	public static<T> T element(@NotNull Collection<? extends T> collection ) {
		int size = collection.size();
		return size > 0 ? (T)(collection.toArray()[nextInt(size)]) : null;
	}

	@SafeVarargs
	public static<T> T oneOf(T... array ) {
		return array[nextInt(array.length)];
	}
}
