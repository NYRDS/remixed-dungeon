

package com.watabou.utils;

import com.nyrds.LuaInterface;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@LuaInterface
public class Random {

	// the seeded stream consumed by game logic - seeded per run via seedNewGame(),
	// advanced only while a deterministic scope is open (logic step, level gen)
	private static final java.util.Random gameRng = new java.util.Random();

	// unseeded stream for render-thread visuals (particles, sprites) - must never
	// advance the game stream or lockstep determinism breaks
	private static final java.util.Random visualRng = new java.util.Random();

	// deterministic scope nesting; logic runs on a single thread but save/load may
	// run concurrently with nothing, so an atomic counter is cheap insurance
	private static final AtomicInteger deterministicScope = new AtomicInteger();

	public static void enterDeterministicScope() {
		deterministicScope.incrementAndGet();
	}

	public static void exitDeterministicScope() {
		if (deterministicScope.decrementAndGet() < 0) {
			deterministicScope.set(0);
			com.watabou.pixeldungeon.utils.GLog.w("Random: unbalanced exitDeterministicScope");
		}
	}

	// seed the game stream for a new run or a resumed save
	public static void seedNewGame(long seed) {
		gameRng.setSeed(seed);
	}

	private static double nextDouble() {
		return (deterministicScope.get() > 0 ? gameRng : visualRng).nextDouble();
	}

	private static int nextInt(int bound) {
		return (deterministicScope.get() > 0 ? gameRng : visualRng).nextInt(bound);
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
