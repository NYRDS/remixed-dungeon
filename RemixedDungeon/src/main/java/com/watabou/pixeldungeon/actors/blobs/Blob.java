
package com.watabou.pixeldungeon.actors.blobs;

import com.nyrds.LuaInterface;
import com.nyrds.pixeldungeon.mechanics.NamedEntityKind;
import com.nyrds.util.ModError;
import com.watabou.pixeldungeon.Dungeon;
import com.watabou.pixeldungeon.actors.Actor;
import com.watabou.pixeldungeon.effects.BlobEmitter;
import com.watabou.pixeldungeon.levels.Level;
import com.watabou.pixeldungeon.utils.BArray;
import com.watabou.pixeldungeon.utils.Utils;
import com.watabou.utils.Bundle;
import java.util.Arrays;
import lombok.Getter;
import lombok.Setter;

public class Blob extends Actor implements NamedEntityKind {

    //GLog.debug("%s blob %d", getEntityKind(), volume);
    @Setter
    @Getter
    private int volume;

	public    int[] cur;
	protected int[] off;

	@Getter
    @Setter
    static private int width;
	@Getter
    @Setter
    static private int height;

	public BlobEmitter emitter;

	// kind identity for data blobs (ScriptBlob); null on the wave-2 java blobs
	// (the wells + alchemy pot), whose kinds stay their class simple names
	protected String blobKind;

	protected Blob() {
		cur = new int[getLength()];
		off = new int[getLength()];

		setVolume(0);
	}

	protected Blob(String kind) {
		this();
		this.blobKind = kind;
	}

	public void reinit() {
		cur = new int[getLength()];
		off = new int[getLength()];

		setVolume(0);
	}

	private static final String CUR   = "cur";
	private static final String START = "start";

	@Override
	public void storeInBundle(Bundle bundle) {
		super.storeInBundle(bundle);

		if (getVolume() > 0) {

			int start;
			for (start = 0; start < getLength(); start++) {
				if (cur[start] > 0) {
					break;
				}
			}
			int end;
			for (end = getLength() - 1; end > start; end--) {
				if (cur[end] > 0) {
					break;
				}
			}

			bundle.put(START, start);
			bundle.put(CUR, trim(start, end + 1));

		}
	}

	private int[] trim(int start, int end) {
		int len = end - start;
		int[] copy = new int[len];
		System.arraycopy(cur, start, copy, 0, len);
		return copy;
	}

	@Override
	public void restoreFromBundle(Bundle bundle) {

		super.restoreFromBundle(bundle);

		int[] data = bundle.getIntArray(CUR);

		int start = bundle.getInt(START);
		for (int i = 0; i < data.length; i++) {
			cur[i + start] = data[i];
			setVolume(getVolume() + data[i]);
		}
	}

	@Override
	public void act() {

		spend(TICK);

		if (getVolume() > 0) {

			setVolume(0);
			evolve();

			int[] tmp = off;
			off = cur;
			cur = tmp;

		}
	}

	public void use(BlobEmitter emitter) {
		this.emitter = emitter;
	}

	protected void evolve() {
		diffusionPass(BArray.not(Dungeon.level.solid, null));
	}

	// the 4-neighbor diffusion pass: reads cur[], writes off[] and accumulates
	// volume from off[]; shared by the java blobs and ScriptBlob(MODE_DIFFUSION)
	protected void diffusionPass(boolean[] notBlocking) {
		for (int i = 1; i < getHeight() - 1; i++) {

			int from = i * getWidth() + 1;
			int to = from + getWidth() - 2;

			for (int pos = from; pos < to; pos++) {
				if (notBlocking[pos]) {

					int count = 1;
					int sum = cur[pos];

					if (notBlocking[pos - 1]) {
						sum += cur[pos - 1];
						count++;
					}
					if (notBlocking[pos + 1]) {
						sum += cur[pos + 1];
						count++;
					}
					if (notBlocking[pos - getWidth()]) {
						sum += cur[pos - getWidth()];
						count++;
					}
					if (notBlocking[pos + getWidth()]) {
						sum += cur[pos + getWidth()];
						count++;
					}

					int value = sum >= count ? (sum / count) - 1 : 0;
					off[pos] = value;

					setVolume(getVolume() + value);
				} else {
					off[pos] = 0;
				}
			}
		}
	}

	public void seed(int cell, int amount) {
		checkSeedCell(cell);
		cur[cell] += amount;
		setVolume(getVolume() + amount);
	}

	public void seed(int x,int y, int amount) {
		seed(x+y*width,amount);
	}

	public void clearBlob(int cell) {
		setVolume(getVolume() - cur[cell]);
		cur[cell] = 0;
	}


	public void clearAllBlob() {
		setVolume(0);
		//set all elements of cur to 0
		Arrays.fill(cur, 0);
	}

	public String tileDesc() {
		return null;
	}

	@LuaInterface
	public static Blob seed(int cell, int amount, String kind) {
		return seed(Dungeon.level, cell, amount, kind);
	}

	@LuaInterface
	public static Blob seed(Level level, int cell, int amount, String kind) {
		Blob gas = level.blobAt(kind);
		if (gas == null) {
			gas = BlobFactory.byKind(kind);
			if (gas == null) {
				throw new com.nyrds.util.ModError("unknown blob kind: " + kind);
			}
			level.blobPut(kind, gas);
		}

		gas.seed(cell, amount);

		return gas;
	}

    public static int getLength() {
		return width * height;
	}

	@Override
	public String getEntityKind() {
		if (blobKind != null) {
			return blobKind;
		}
        return super.getEntityKind();
    }

	@Override
	public String name() {
		return getEntityKind();
	}

	protected void checkSeedCell(int cell) {
		if(cell<0 || cell > this.cur.length) {
			throw new ModError(Utils.format("Bad cell %d for blob %s", cell, getEntityKind()));
		}
	}

}
