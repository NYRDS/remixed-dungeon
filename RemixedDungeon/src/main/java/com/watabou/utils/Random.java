

package com.watabou.utils;

import com.nyrds.LuaInterface;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@LuaInterface
public class Random {

	// The seeded game stream: SplitMix64 over an owned state word. java.util.Random
	// keeps its seed private, so the stream position could not be saved - every
	// load rewound the run to its first roll. Plain long arithmetic, identical on
	// every platform.
	private static final AtomicLong state = new AtomicLong();

	private static final long GOLDEN = 0x9E3779B97F4A7C15L;

	// Draws taken outside any deterministic scope are not reproducible - they go
	// to an unseeded stream and are counted, so a leak shows up instead of
	// silently desyncing a peer. Visuals must use RandomVisual, not this path.
	private static final java.util.Random outOfScopeRng = new java.util.Random();
	private static final AtomicInteger outOfScopeDraws = new AtomicInteger();

	// Scope nesting is per thread: the level loader and the ranking preview run
	// on their own threads, and a global counter would make an unscoped thread
	// (render, ui) draw from the game stream whenever some other thread is inside
	// a scope.
	private static final ThreadLocal<int[]> scopeDepth = ThreadLocal.withInitial(() -> new int[1]);

	public static void enterDeterministicScope() {
		scopeDepth.get()[0]++;
	}

	public static void exitDeterministicScope() {
		int[] depth = scopeDepth.get();
		if (--depth[0] < 0) {
			depth[0] = 0;
			com.watabou.pixeldungeon.utils.GLog.w("Random: unbalanced exitDeterministicScope");
		}
	}

	// seed the game stream for a new run
	public static void seedNewGame(long seed) {
		state.set(seed);
	}

	// exact stream position - persisted in the game bundle, restored on load
	public static long getState() {
		return state.get();
	}

	public static void setState(long newState) {
		state.set(newState);
	}

	public static int getOutOfScopeDraws() {
		return outOfScopeDraws.get();
	}

	private static long nextLong() {
		if (scopeDepth.get()[0] <= 0) {
			// first offenders with their call site - a gameplay leak is otherwise invisible
			if (outOfScopeDraws.incrementAndGet() <= 3) {
				StackTraceElement[] trace = new Exception().getStackTrace();
				com.watabou.pixeldungeon.utils.GLog.toFile("Random: draw outside deterministic scope: %s -> %s",
						trace.length > 2 ? trace[2] : "?", trace.length > 3 ? trace[3] : "?");
			}
			return outOfScopeRng.nextLong();
		}
		long z = state.getAndAdd(GOLDEN);
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	private static double nextDouble() {
		return (nextLong() >>> 11) * 0x1.0p-53;
	}

	// java.util.Random.nextInt(bound) algorithm over the 31 high bits
	// (rejection sampling, unbiased like the original)
	private static int nextInt(int bound) {
		if (bound <= 0) {
			throw new IllegalArgumentException("bound must be positive");
		}
		int r = (int) (nextLong() >>> 33);
		int m = bound - 1;
		if ((bound & m) == 0) {
			return (int) ((bound * (long) r) >> 31);
		}
		// a rejected draw must fetch fresh bits - reusing them spins forever
		int u = r;
		while (true) {
			int val = u % bound;
			if (u - val + m >= 0) {
				return val;
			}
			u = (int) (nextLong() >>> 33);
		}
	}

	// scoped-stream accessors for the lua math.random binding (RpdMathLib)
	public static double nextStreamDouble() {
		return nextDouble();
	}

	public static int nextStreamInt(int bound) {
		return nextInt(bound);
	}

	// Fisher-Yates over the scoped stream - Collections.shuffle() would consume
	// its own private unseeded Random and bypass determinism entirely
	public static void shuffle(@NotNull List<?> list) {
		for (int i = list.size() - 1; i > 0; i--) {
			int j = nextInt(i + 1);
			Collections.swap(list, i, j);
		}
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
		return max > 0 ? (int)(nextDouble() * max) : 0;
	}

	public static int Int( int min, int max ) {
		return min + (int)(nextDouble() * (max - min));
	}

	public static int IntRange( int min, int max ) {
		return min + (int)(nextDouble() * (max - min + 1));
	}

	public static int NormalIntRange( int min, int max ) {
		return min + (int)((nextDouble() + nextDouble()) * (max - min + 1) / 2f);
	}

	public static int chances(@NotNull ArrayList<Float> values) {
		return chances(values.toArray(new Float[0]));
	}

	public static int chances(@NotNull Float[] floats ) {

		int length = floats.length;

		float sum = floats[0];
		for (int i=1; i < length; i++) {
			sum += floats[i];
		}

		float value = Float( sum );
		sum = floats[0];
		for (int i=0; i < length; i++) {
			if (value <= sum) {
				return i;
			}
			sum += floats[i + 1];
		}

		return 0;
	}

	public static int chances(@NotNull float[] floats ) {

		int length = floats.length;

		float sum = floats[0];
		for (int i=1; i < length; i++) {
			sum += floats[i];
		}

		float value = Float( sum );
		sum = floats[0];
		for (int i=0; i < length; i++) {
			if (value <= sum) {
				return i;
			}
			sum += floats[i + 1];
		}

		return 0;
	}

	@Contract
	@SuppressWarnings("unchecked")
	public static <K> K chances( Map<K,Float> chances ) {

		if(chances.isEmpty()){
			return null;
		}

		int size = chances.size();

		K[] values = (K[])chances.keySet().toArray();

		float[] probs = new float[size];
		float sum = 0;
		for (int i=0; i < size; i++) {
			probs[i] = chances.get( values[i] );
			sum += probs[i];
		}

		float value = Float( sum );

		sum = probs[0];
		for (int i=0; i < size; i++) {
			if (value <= sum) {
				return values[i];
			}
			sum += probs[i + 1];
		}

		return values[size-1];
	}

	public static int index( Collection<?> collection ) {
		return (int)(nextDouble() * collection.size());
	}

	@SafeVarargs
	public static<T> T oneOf(T... array ) {
		return array[(int)(nextDouble() * array.length)];
	}

	public static<T> T element( T[] array ) {
		return element( array, array.length );
	}

	public static<T> T element( T[] array, int max ) {
		return array[(int)(nextDouble() * max)];
	}

	@Nullable
	@SuppressWarnings("unchecked")
	public static<T> T element(@NotNull Collection<? extends T> collection ) {
		int size = collection.size();
		return size > 0 ?
				(T)(collection.toArray()[(int) (nextDouble() * size)]):
			null;
	}
}
