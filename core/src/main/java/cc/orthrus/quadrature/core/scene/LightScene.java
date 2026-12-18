package cc.orthrus.quadrature.core.scene;

import cc.orthrus.quadrature.core.terrain.CubeKey;
import cc.orthrus.quadrature.core.terrain.StateNumber;

import java.util.HashMap;
import java.util.Map;

/**
 * The world as lighting needs it, independent of any view: for every cell of every cube that has been
 * taken, which block state it holds, and for every block state, how it treats light.
 *
 * <p>A cell holds one number, the state's identity ({@link StateNumber}, 20 bits), 0 for air. A cube
 * whose cells differ keeps the states it holds in a list of its own, and for each cell its place in
 * the list: a byte when the list is no longer than 256, two bytes otherwise. What a state does to light is kept
 * once for the state: whether it blocks light as a whole cube does, how much it emits and how much it
 * holds back, each on the game's scale of 0 to 15.
 *
 * <p>A block may give light by where it stands and not by its state alone, as one of many kinds a single
 * state carries. A cell whose block gives another light than its state's carries that light beside the
 * number ({@link #withLight}); {@link #emission(int, int, int)} answers for a cell, and every other
 * question of a cell is answered by its state. What a block holds back and whether it blocks are its
 * state's everywhere.
 *
 * <p>Three answers are kept apart for a cell: it is air, it holds something, or nothing is known of it.
 * A cube that has not been taken, because it is not loaded or has not come up yet, is not known; it is
 * never reported as empty.
 *
 * <p>Every change advances one counter, and the cube changed takes the counter's value as its
 * generation. A consumer remembers the value it last saw and is told which cubes changed since, each
 * once. The unit of change is the cube.
 *
 * <p>Used from one thread.
 */
public final class LightScene {

    /** Cells along a cube's edge. */
    public static final int EDGE = 16;
    /** Cells in a cube. */
    public static final int CELLS = EDGE * EDGE * EDGE;
    /** The state that is air. */
    public static final int AIR = 0;
    /** How many distinct states a cell's number can name: every number 20 bits do. */
    public static final int STATES = StateNumber.LIMIT;
    /** In a cell as it is put: set where the cell carries a light of its own, in the four bits below this one. */
    private static final int OWN_LIGHT = 1 << StateNumber.BITS + 4;

    /**
     * A cell whose block gives, where it stands, another light than its state's: the state's number with
     * that light, as {@link #put} and {@link #putUniform} take it. A cell whose block gives its state's
     * light is the state's number alone.
     *
     * @param light the light the block gives there, 0 to 15
     */
    public static int withLight(int state, int light) {
        if (light < 0 || light > 15) {
            throw new IllegalArgumentException("Light runs from 0 to 15: " + light);
        }
        return state & StateNumber.MASK | light << StateNumber.BITS | OWN_LIGHT;
    }

    /** Whether a cell as it is put is a state's number, alone or with a light of its own. */
    private static boolean valid(int cell) {
        return cell >>> StateNumber.BITS == 0 || cell >>> StateNumber.BITS + 4 == 1;
    }

    /** What is known of a cell. */
    public enum Cell {
        /** The cell's cube has not been taken: it is not loaded, or has not come up yet. */
        NOT_AVAILABLE,
        /** The cell holds air. */
        KNOWN_AIR,
        /** The cell holds a block; the state says what it does to light. */
        RESIDENT_SOLID
    }

    /** Receives what changed. */
    public interface Changes {
        /**
         * More changed than the scene remembers: forget everything held. Every cube now in the scene
         * follows as {@link #updated}.
         */
        void everything();

        /** A cube's cells were taken or replaced. */
        void updated(int cubeX, int cubeY, int cubeZ, long generation);

        /** A cube is no longer known. */
        void removed(int cubeX, int cubeY, int cubeZ);
    }

    private static final int DEFINED = 0x8000;
    private static final int BLOCKS = 0x0100;
    private static final byte UPDATED = 0;
    private static final byte REMOVED = 1;

    private static final class Cube {
        /**
         * The states the cube's cells hold, each with its light where a cell carries one of its own, or null
         * when all hold {@link #uniform}.
         */
        int[] list;
        /** Each cell's place in {@link #list} when it is 256 long at most; else null. */
        byte[] small;
        /** Each cell's place in {@link #list} when it is longer; else null. */
        short[] wide;
        int uniform;
        /** A bit for each cell that blocks light, or null when none or all do. */
        long[] blocking;
        /** Whether any cell carries a light of its own. */
        boolean ownLight;
        long generation;
    }

    /** For each state: defined, blocks light, emission and transmission; lengthened as states past it are defined. */
    private short[] states;
    /** Scratch for {@link #put}: a table from state to place in the list, and the places used. */
    private final int[] placeKeys = new int[2 * CELLS];
    private final short[] placeValues = new short[2 * CELLS];
    private final boolean[] placeUsed = new boolean[2 * CELLS];
    private final int[] placeTouched = new int[CELLS];
    private final int[] listScratch = new int[CELLS];
    private final short[] indexScratch = new short[CELLS];
    private long cellBytes;
    private final Map<Long, Cube> cubes = new HashMap<>();
    private final Map<Long, Long> removals = new HashMap<>();
    private final long[] logKey;
    private final long[] logStamp;
    private final byte[] logKind;
    /** Changes ever logged; the log holds the last {@code logKey.length} of them. */
    private long logged;
    private long version;
    private int mixed;
    private long statesDefined;

    public LightScene() {
        this(16_384);
    }

    /** @param remembered how many changes are kept for consumers that ask later */
    public LightScene(int remembered) {
        this(remembered, 4096);
    }

    /**
     * @param remembered how many changes are kept for consumers that ask later
     * @param registered the state table's length to begin with: the numbers registered
     */
    public LightScene(int remembered, int registered) {
        this.states = new short[StateNumber.roundUp(registered)];
        logKey = new long[remembered];
        logStamp = new long[remembered];
        logKind = new byte[remembered];
        // Air is known from the start: it emits nothing and holds nothing back.
        states[AIR] = (short) DEFINED;
    }

    // Block states.

    /**
     * Says what a state does to light.
     *
     * @param emission     the light it gives, 0 to 15
     * @param transmission how much light it holds back, 0 for none to 15 for all
     * @param blocks       whether it blocks light as an opaque whole cube does
     */
    public void defineState(int state, int emission, int transmission, boolean blocks) {
        if (emission < 0 || emission > 15 || transmission < 0 || transmission > 15) {
            throw new IllegalArgumentException("Emission and transmission run from 0 to 15");
        }
        if (state < 0 || state >= STATES) {
            throw new IllegalArgumentException("A state's number runs from 0 to 2^20 - 1: " + state);
        }
        if (state >= states.length) {
            int grown = states.length;
            while (grown <= state) {
                grown *= 2;
            }
            states = java.util.Arrays.copyOf(states, Math.min(grown, STATES));
        }
        states[state] = (short) (DEFINED | (blocks ? BLOCKS : 0) | emission << 4 | transmission);
        statesDefined++;
    }

    /** How many times a state has been defined: when this moves on, the table has changed. */
    public long statesDefined() {
        return statesDefined;
    }

    public boolean stateDefined(int state) {
        return (entry(state) & DEFINED) != 0;
    }

    /** The light the state gives, 0 to 15. */
    public int emission(int state) {
        return entry(state) >> 4 & 15;
    }

    /** How much light passes through the state, 0 to 15. */
    public int transmission(int state) {
        return entry(state) & 15;
    }

    /** Whether the state stops light. */
    public boolean blocksLight(int state) {
        return (entry(state) & BLOCKS) != 0;
    }

    private int entry(int state) {
        return state >= 0 && state < states.length ? states[state] : 0;
    }

    /** The state table's length: a state past it has never been defined. A multiple of 32. */
    public int stateCapacity() {
        return states.length;
    }

    /**
     * The table as a consumer would copy it: for each state, emission in bits 4 to 7, transmission in 0
     * to 3, blocks in bit 8. A new array once a state past its length is defined.
     */
    public short[] stateTable() {
        return states;
    }

    // Cubes.

    /** Where a cell lies in a cube's array: x fastest, then z, then y. */
    public static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    /**
     * Takes a cube's cells, replacing what was held. The cells are kept as a list of the states held
     * and a place in it for each cell, unless every cell holds the same state, in which case only that
     * state is kept.
     *
     * @param cells    the state of each cell, as {@link #index} orders them, with its light where the cell
     *                 gives another than its state's ({@link #withLight})
     * @param blocking a bit for each cell that blocks light, in the same order, 64 words
     */
    public void put(int cubeX, int cubeY, int cubeZ, int[] cells, long[] blocking) {
        int count = list(cells);
        if (count == 1) {
            putUniform(cubeX, cubeY, cubeZ, cells[0]);
            return;
        }
        Cube cube = cube(cubeX, cubeY, cubeZ);
        if (cube.list == null) {
            cube.blocking = new long[CELLS / 64];
            mixed++;
        } else {
            cellBytes -= bytes(cube);
        }
        cube.list = java.util.Arrays.copyOf(listScratch, count);
        cube.ownLight = false;
        for (int listed : cube.list) {
            cube.ownLight |= listed >= STATES;
        }
        if (count <= 256) {
            cube.wide = null;
            if (cube.small == null) {
                cube.small = new byte[CELLS];
            }
            for (int i = 0; i < CELLS; i++) {
                cube.small[i] = (byte) indexScratch[i];
            }
        } else {
            cube.small = null;
            if (cube.wide == null) {
                cube.wide = new short[CELLS];
            }
            System.arraycopy(indexScratch, 0, cube.wide, 0, CELLS);
        }
        cellBytes += bytes(cube);
        System.arraycopy(blocking, 0, cube.blocking, 0, CELLS / 64);
        changed(CubeKey.of(cubeX, cubeY, cubeZ), cube);
    }

    /** Fills the scratch list with the states the cells hold and the scratch indices with each cell's place. */
    private int list(int[] cells) {
        for (int state : cells) {
            if (!valid(state)) {
                throw new IllegalArgumentException("A state's number runs from 0 to 2^20 - 1: " + state);
            }
        }
        int count = 0;
        int last = 0;
        int lastIndex = -1;
        for (int cell = 0; cell < CELLS; cell++) {
            int state = cells[cell];
            if (lastIndex >= 0 && state == last) {
                // Neighboring cells mostly hold the same state.
                indexScratch[cell] = (short) lastIndex;
                continue;
            }
            int at = (state * 0x9E3779B1 >>> 19) & placeKeys.length - 1;
            while (placeUsed[at] && placeKeys[at] != state) {
                at = at + 1 & placeKeys.length - 1;
            }
            int index;
            if (placeUsed[at]) {
                index = placeValues[at];
            } else {
                index = count;
                placeUsed[at] = true;
                placeKeys[at] = state;
                placeValues[at] = (short) index;
                placeTouched[count] = at;
                listScratch[count++] = state;
            }
            indexScratch[cell] = (short) index;
            last = state;
            lastIndex = index;
        }
        for (int i = 0; i < count; i++) {
            placeUsed[placeTouched[i]] = false;
        }
        return count;
    }

    private static long bytes(Cube cube) {
        return (long) cube.list.length * 4 + (cube.small != null ? CELLS : CELLS * 2) + CELLS / 8;
    }

    /**
     * Takes a cube all of whose cells hold one state, as a cube of air does, and give one light: the state's
     * number, with the light where it is not the state's ({@link #withLight}).
     */
    public void putUniform(int cubeX, int cubeY, int cubeZ, int state) {
        if (!valid(state)) {
            throw new IllegalArgumentException("A state's number runs from 0 to 2^20 - 1: " + state);
        }
        Cube cube = cube(cubeX, cubeY, cubeZ);
        if (cube.list != null) {
            cellBytes -= bytes(cube);
            cube.list = null;
            cube.small = null;
            cube.wide = null;
            cube.blocking = null;
            mixed--;
        }
        cube.uniform = state;
        cube.ownLight = state >= STATES;
        changed(CubeKey.of(cubeX, cubeY, cubeZ), cube);
    }

    private Cube cube(int cubeX, int cubeY, int cubeZ) {
        return cubes.computeIfAbsent(CubeKey.of(cubeX, cubeY, cubeZ), key -> new Cube());
    }

    private void changed(long key, Cube cube) {
        cube.generation = ++version;
        removals.remove(key);
        log(key, version, UPDATED);
    }

    /** Forgets a cube, as when it is unloaded. */
    public void remove(int cubeX, int cubeY, int cubeZ) {
        long key = CubeKey.of(cubeX, cubeY, cubeZ);
        Cube cube = cubes.remove(key);
        if (cube == null) {
            return;
        }
        if (cube.list != null) {
            cellBytes -= bytes(cube);
            mixed--;
        }
        removals.put(key, ++version);
        log(key, version, REMOVED);
    }

    /** Forgets every cube, as when the world is left. A consumer is told to forget everything too. */
    public void clear() {
        cubes.clear();
        removals.clear();
        mixed = 0;
        cellBytes = 0;
        version++;
        // Nothing before this is remembered, so a consumer that saw any of it starts again.
        logged += logKey.length;
        java.util.Arrays.fill(logStamp, version);
        java.util.Arrays.fill(logKind, (byte) -1);
    }

    private void log(long key, long stamp, byte kind) {
        int at = (int) (logged % logKey.length);
        if (logged >= logKey.length && logKind[at] == REMOVED) {
            // The removal being forgotten need not be remembered as the cube's last word either.
            Long last = removals.get(logKey[at]);
            if (last != null && last == logStamp[at]) {
                removals.remove(logKey[at]);
            }
        }
        logKey[at] = key;
        logStamp[at] = stamp;
        logKind[at] = kind;
        logged++;
    }

    // Queries.

    /** What is known of the cell at a block position. */
    public Cell cell(int blockX, int blockY, int blockZ) {
        int state = state(blockX, blockY, blockZ);
        return state < 0 ? Cell.NOT_AVAILABLE : state == AIR ? Cell.KNOWN_AIR : Cell.RESIDENT_SOLID;
    }

    /** The state at a block position, or -1 when the cell is not available. */
    public int state(int blockX, int blockY, int blockZ) {
        Cube cube = cubes.get(CubeKey.of(blockX >> 4, blockY >> 4, blockZ >> 4));
        if (cube == null) {
            return -1;
        }
        return held(cube, blockX, blockY, blockZ) & StateNumber.MASK;
    }

    /**
     * The light the block at a position gives, 0 to 15: the cell's own where it carries one, else its
     * state's; -1 when the cell is not available.
     */
    public int emission(int blockX, int blockY, int blockZ) {
        Cube cube = cubes.get(CubeKey.of(blockX >> 4, blockY >> 4, blockZ >> 4));
        if (cube == null) {
            return -1;
        }
        int held = held(cube, blockX, blockY, blockZ);
        return held >= STATES ? held >>> StateNumber.BITS & 15 : emission(held);
    }

    /** A cell as it was put: its state's number, with its light where it carries one. */
    private static int held(Cube cube, int blockX, int blockY, int blockZ) {
        return cube.list == null ? cube.uniform : cube.list[place(cube, index(blockX, blockY, blockZ))];
    }

    /** Whether a cube's cells are held. */
    public boolean has(int cubeX, int cubeY, int cubeZ) {
        return cubes.containsKey(CubeKey.of(cubeX, cubeY, cubeZ));
    }

    /** A cube's generation, or -1 when it is not held. */
    public long generation(int cubeX, int cubeY, int cubeZ) {
        Cube cube = cubes.get(CubeKey.of(cubeX, cubeY, cubeZ));
        return cube == null ? -1 : cube.generation;
    }

    private static int place(Cube cube, int index) {
        return cube.small != null ? cube.small[index] & 0xFF : cube.wide[index] & 0xFFFF;
    }

    /**
     * Writes a cube's cells as {@link #index} orders them, the state's number in each.
     *
     * @return false, writing nothing, when the cube is not held or holds one state throughout, which
     *         {@link #uniformState} gives
     */
    public boolean cells(int cubeX, int cubeY, int cubeZ, int[] into) {
        Cube cube = cubes.get(CubeKey.of(cubeX, cubeY, cubeZ));
        if (cube == null || cube.list == null) {
            return false;
        }
        for (int i = 0; i < CELLS; i++) {
            into[i] = cube.list[place(cube, i)] & StateNumber.MASK;
        }
        return true;
    }

    /** The state every cell of a cube holds, or -1 when the cube is not held or its cells differ. */
    public int uniformState(int cubeX, int cubeY, int cubeZ) {
        Cube cube = cubes.get(CubeKey.of(cubeX, cubeY, cubeZ));
        return cube == null || cube.list != null ? -1 : cube.uniform & StateNumber.MASK;
    }

    /**
     * A bit for each cell of a cube that blocks light, 64 words, or null when the cube is not held or
     * holds one state throughout. The array is the scene's own.
     */
    public long[] blocking(int cubeX, int cubeY, int cubeZ) {
        Cube cube = cubes.get(CubeKey.of(cubeX, cubeY, cubeZ));
        return cube == null ? null : cube.blocking;
    }

    /** The counter's value now: what a consumer that has seen everything remembers. */
    public long version() {
        return version;
    }

    /**
     * Tells a consumer what changed after the counter stood at {@code seen}: each cube once, as it is
     * now.
     *
     * @return the value to pass next time
     */
    public long changesSince(long seen, Changes changes) {
        if (seen >= version) {
            return version;
        }
        long held = Math.min(logged, logKey.length);
        long oldest = logged - held;
        int first = (int) (oldest % logKey.length);
        // Everything, if the consumer has never asked, or if a change it has not seen is no longer
        // remembered: one pushed out of the log, or everything from before the scene was cleared.
        boolean all = seen < 0 || held == 0 || oldest > 0 && logStamp[first] > seen + 1
            || logKind[first] < 0 && logStamp[first] > seen;
        if (all) {
            changes.everything();
            for (Map.Entry<Long, Cube> entry : cubes.entrySet()) {
                long key = entry.getKey();
                changes.updated(CubeKey.x(key), CubeKey.y(key), CubeKey.z(key), entry.getValue().generation);
            }
            return version;
        }
        for (long i = oldest; i < logged; i++) {
            int at = (int) (i % logKey.length);
            long stamp = logStamp[at];
            if (stamp <= seen) {
                continue;
            }
            long key = logKey[at];
            if (logKind[at] == UPDATED) {
                // Only a cube's latest state is told: an older entry for it is passed over.
                Cube cube = cubes.get(key);
                if (cube != null && cube.generation == stamp) {
                    changes.updated(CubeKey.x(key), CubeKey.y(key), CubeKey.z(key), stamp);
                }
            } else if (logKind[at] == REMOVED) {
                Long last = removals.get(key);
                if (last != null && last == stamp && !cubes.containsKey(key)) {
                    changes.removed(CubeKey.x(key), CubeKey.y(key), CubeKey.z(key));
                }
            }
        }
        return version;
    }

    // Accounting.

    /** Cubes held. */
    public int cubes() {
        return cubes.size();
    }

    /** Cubes held whose cells differ, each with an array of its own. */
    public int mixedCubes() {
        return mixed;
    }

    /** The bytes the cells (lists and places) and blocking bits of the cubes held take. */
    public long cellBytes() {
        return cellBytes;
    }

    /**
     * Counts the cells that carry a light of their own, by that light. It walks every cube held and the
     * cells of each that holds such a cell: for a report, not for a frame.
     *
     * @param byLight added to: for each light 0 to 15, the cells that carry it; 16 long
     * @return the cubes that hold such a cell
     */
    public int ownLights(long[] byLight) {
        int holding = 0;
        for (Cube cube : cubes.values()) {
            if (!cube.ownLight) {
                continue;
            }
            holding++;
            if (cube.list == null) {
                byLight[cube.uniform >>> StateNumber.BITS & 15] += CELLS;
                continue;
            }
            for (int i = 0; i < CELLS; i++) {
                int held = cube.list[place(cube, i)];
                if (held >= STATES) {
                    byLight[held >>> StateNumber.BITS & 15]++;
                }
            }
        }
        return holding;
    }
}
