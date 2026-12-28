package com.nyrds.platform.app;

import com.nyrds.pixeldungeon.ai.MobAi;
import com.nyrds.pixeldungeon.mobs.common.MobFactory;
import com.nyrds.platform.game.Game;
import com.nyrds.pixeldungeon.game.GameLoop;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.actors.Char;
import com.watabou.pixeldungeon.actors.mobs.Fraction;
import com.watabou.pixeldungeon.actors.hero.Hero;
import com.watabou.pixeldungeon.actors.mobs.Mob;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.scenes.GameScene;
import com.watabou.utils.Random;

import java.lang.reflect.Constructor;
import java.util.Collections;

/**
 * Turn-duration vs pet-count benchmark (bd 4gn2): enters a quiet scripted
 * level, removes the random mobs, spawns N hero pets, then times full
 * simulation rounds (every actor acts once - the cost the player pays for
 * one hero turn). Pets run their real Wandering AI, so each turn pays the
 * per-pet FoV shadowcast + AI lua + enemy scan + path search, and the
 * scheduler sorts the queue once per actor turn.
 *
 * Two pet postures per count:
 *   passive  - Passive AI state: the per-turn floor (FoV + scheduling only)
 *   wandering - stock Wandering AI: pets drift toward random destinations
 *               (the common "hero has a pile of pets" load)
 *
 * Headless: nothing is drawn, so sprite/render costs are NOT in these
 * numbers - everything else is the real code path.
 *
 * Columns: mode pets cells actors avgMs maxMs p95Ms rounds
 */
public class PetTurnBench {

	private static final long SCENE_TIMEOUT_MS = 30000;
	private static final long SCENE_SETTLE_FRAMES = 10;
	private static final int WARMUP = 10;

	public static void run(String levelClassName, String levelId, int[] sizes, int[] petCounts, int rounds, long seed) {
		System.out.println("PETBENCH level=" + levelClassName + " id=" + levelId + " rounds=" + rounds
				+ " seed=" + seed + " columns: mode pets side cells actors avgMs maxMs p95Ms");

		if (!awaitSceneReady(-SCENE_SETTLE_FRAMES)) {
			System.out.println("PetTurnBench: the game never became ready");
			return;
		}

		for (int side : sizes) {
			for (int pets : petCounts) {
				for (String mode : new String[]{"passive", "wandering"}) {
					long requestedAtFrame = enterLevel(levelClassName, levelId, side, seed, pets, mode);
					if (requestedAtFrame < 0) {
						continue;
					}
					if (!awaitSceneReady(requestedAtFrame)) {
						System.out.println("PETBENCH " + mode + " " + pets + " game scene never became ready");
						continue;
					}
					GameLoop.pushUiTaskAndWait(() -> measure(mode, pets, side, rounds));
				}
			}
		}

		GameLoop.pushUiTaskAndWait(() -> Game.exit(0));
	}

	// returns the frame counter when the scene switch was requested, -1 on failure
	private static long enterLevel(String levelClassName, String levelId, int side, long seed,
	                               int pets, String mode) {
		long[] requestedAtFrame = {-1};
		GameLoop.pushUiTaskAndWait(() -> {
			try {
				@SuppressWarnings("unchecked")
				Constructor<? extends Level> ctor =
						(Constructor<? extends Level>) Class.forName(levelClassName).getConstructor();

				Level level = ctor.newInstance();
				level.levelId = levelId;
				GameLoop.loadingOrSaving.incrementAndGet();
				Random.seedNewGame(seed);
				Random.enterDeterministicScope();
				try {
					level.create(side, side);
				} finally {
					Random.exitDeterministicScope();
					GameLoop.loadingOrSaving.decrementAndGet();
				}

				Dungeon.level = level;
				Dungeon.switchLevel(level, level.entrance, Collections.emptyList());

				Dungeon.hero().ht(1000000);
				Dungeon.hero().hp(1000000);

				clearMobs(level);
				spawnPets(level, Dungeon.hero(), pets, mode);

				GameLoop.switchScene(GameScene.class);
				requestedAtFrame[0] = GameLoop.instance().framesSinceInit;
			} catch (Exception e) {
				System.out.println("PETBENCH could not enter the level: " + e);
				e.printStackTrace(System.out);
			}
		});
		return requestedAtFrame[0];
	}

	private static void clearMobs(Level level) {
		for (Mob mob : level.getCopyOfMobsArray()) {
			mob.destroy();
		}
		level.mobs.clear();
	}

	private static void spawnPets(Level level, Hero hero, int pets, String mode) {
		for (int i = 0; i < pets; i++) {
			Mob pet = MobFactory.mobByName("Rat");
			int cell = i == 0
					? level.getEmptyCellNextTo(hero.getPos())
					: level.randomRespawnCell();
			if (!level.cellValid(cell)) {
				break;
			}
			pet.setPos(cell);
			pet.ht(1000000);
			pet.hp(1000000);
			level.spawnMob(pet, 0, hero.getPos());
			// the makePet core (fraction + owner) without the canBePet gate -
			// data-driven rats keep canBePet=false in their json
			pet.setFraction(Fraction.HEROES);
			pet.setOwnerId(hero.getId());
			if (mode.equals("passive")) {
				pet.setState(MobAi.getStateByTag("Passive"));
			}
		}
		// combat load: hostile skeletons the pets must fight (they run the
		// full chooseEnemy + friendly-chain + attack path every turn)
		for (int i = 0; i < pets / 3; i++) {
			Mob foe = MobFactory.mobByName("Skeleton");
			int cell = level.randomRespawnCell();
			if (!level.cellValid(cell)) {
				break;
			}
			foe.setPos(cell);
			foe.ht(1000000);
			foe.hp(1000000);
			level.spawnMob(foe, 0, hero.getPos());
			foe.setTarget(hero.getPos());
		}
	}

	private static boolean awaitSceneReady(long requestedAtFrame) {
		long deadline = System.currentTimeMillis() + SCENE_TIMEOUT_MS;
		boolean[] ready = new boolean[1];
		while (System.currentTimeMillis() < deadline) {
			GameLoop.pushUiTaskAndWait(() -> ready[0] = GameScene.isSceneReady()
					&& GameLoop.instance().framesSinceInit > requestedAtFrame + SCENE_SETTLE_FRAMES);
			if (ready[0]) {
				return true;
			}
			try {
				Thread.sleep(50);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return false;
			}
		}
		return false;
	}

	private static void measure(String mode, int pets, int side, int rounds) {
		Actor.SCHED_PROFILING = true;
		Actor.resetProfiling();
		// JIT + lazy maps before timing
		for (int i = 0; i < WARMUP + side * side / 500; i++) {
			playRound();
		}

		long[] samples = new long[rounds];
		int played = 0;
		for (int i = 0; i < rounds && Dungeon.hero().isAlive(); i++, played++) {
			long started = System.nanoTime();
			playRound();
			samples[i] = System.nanoTime() - started;
		}

		if (played == 0) {
			System.out.println("PETBENCH " + mode + " " + pets + " the hero died during warm-up");
			return;
		}

		System.out.println(sampleLine(mode, pets, side, Actor.count(), samples, played));
		System.out.println(String.format(
				"PETBENCHsched %s %d sched=%.1fms/turn act=%.1fms/turn nextActorCalls=%d",
				mode, pets,
				Actor.schedNs / 1e6 / played, Actor.actNs / 1e6 / played, Actor.nextActorCalls));
	}

	private static String sampleLine(String mode, int pets, int side, int actors, long[] samples, int played) {
		long sum = 0;
		long max = 0;
		for (int i = 0; i < played; i++) {
			sum += samples[i];
			max = Math.max(max, samples[i]);
		}
		long[] sorted = new long[played];
		System.arraycopy(samples, 0, sorted, 0, played);
		java.util.Arrays.sort(sorted);
		long p95 = sorted[Math.min(played - 1, (int) (played * 0.95))];

		return String.format("PETBENCH %s %d %d %d %d %.3f %.3f %.3f",
				mode, pets, side, side * side, actors,
				sum / 1e6 / played, max / 1e6, p95 / 1e6);
	}

	// every actor acts once: the hero idles a tick, the rest of the queue drains
	private static void playRound() {
		Dungeon.hero().spendAndNext(1f);
		Actor.processTurnBased(0);
	}
}
