package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.connected.Cell;
import cc.orthrus.quadrature.core.connected.Joining;
import cc.orthrus.quadrature.core.connected.SectionReader;
import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import io.github.opencubicchunks.cubicchunks.api.world.word.BlockWords;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.block.Block;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/**
 * The game's answers to the connected textures' core, over the blocks a build reads. An instance belongs to one build
 * thread: it moves its own positions and fills its own caches, unsynchronized.
 *
 * <p>What a build reads does not change while it runs, and up to nine faces of a wall ask about the same neighbor,
 * so each answer is kept until the next {@link #beginCube}. What is read for a see-through layer is noted as deciding
 * the cube's shape, so such a layer takes only the answers read for one. Any other layer takes those too, so a glow in
 * a layer of its own asks nothing the face under it has asked.
 *
 * <p>What a block shows is asked of it each time, for the face and the block that asks, and never kept: a block that
 * shows only its stored state, which is every block that does not take part, costs one test of a flag. The rules are
 * those declared when the build's {@link #beginCube} ran.
 *
 * <p>{@link #covered} asks only the game's face test. A block whose model puts a full face in the quads with no cull
 * side has that face drawn by the mesher whatever the test says, and still counts as covered here.
 */
final class ConnectedWorld implements Joining.View {

    /** The game's registry, for the blocks a section names. */
    static final SectionReader.Blocks BLOCKS = new SectionReader.Blocks() {
        @Override
        public boolean registered(String block) {
            return ForgeRegistries.BLOCKS.containsKey(new ResourceLocation(block));
        }

        @Override
        public String written(String block, String property, String value) {
            IProperty<?> named = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(block))
                .getBlockState().getProperty(property);
            return named == null ? null : rewritten(named, value);
        }
    };

    private static <T extends Comparable<T>> String rewritten(IProperty<T> property, String value) {
        return property.parseValue(value).transform(property::getName).orNull();
    }

    private static <T extends Comparable<T>> String value(IBlockState state, IProperty<T> property) {
        return property.getName(state.getValue(property));
    }

    /** A state of no particular place: its word is 0, and it shows itself. */
    static Cell cell(IBlockState state) {
        return new Seen(state, 0, state.getBlock().getRegistryName().toString(), false);
    }

    /** A state and word: never an actual or extended state, which are computed from the neighbors. */
    private static final class Seen implements Cell {
        private final IBlockState stored;
        private final int word;
        private final String block;
        private final Map<String, String> properties = new HashMap<>();
        /** Whether the block here may show another state than this one. */
        private final boolean appears;

        Seen(IBlockState stored, int word, String block, boolean appears) {
            this.appears = appears;
            this.stored = stored;
            this.word = word;
            this.block = block;
            for (IProperty<?> property : stored.getPropertyKeys()) {
                properties.put(property.getName(), value(stored, property));
            }
        }

        @Override
        public String block() {
            return block;
        }

        @Override
        public Object state() {
            return stored;
        }

        @Override
        public String property(String name) {
            return properties.get(name);
        }

        @Override
        public int word() {
            return word;
        }
    }

    private IBlockAccess world;
    private final Connections connections;
    /** The rules the build at hand judges by. */
    private Connections.Rules rules;
    private final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos face = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos beside = new BlockPos.MutableBlockPos();
    /** The most cells kept: past this many all are forgotten, so that a block of very many words holds no more. */
    static final int MOST_CELLS = 4096;
    /** Whether a face test that threw has been logged, for all meshers. */
    private static final AtomicBoolean THREW = new AtomicBoolean();

    /** One cell for each state and word seen, so that asking about a position makes nothing new. */
    private final Map<IBlockState, Int2ObjectMap<Cell>> cells = new IdentityHashMap<>();
    private int kept;
    private final Map<Block, String> names = new IdentityHashMap<>();

    /** The positions answers are kept for: the cube's own and one beyond on each side. */
    private static final int SPAN = 18;
    /** In a note: whether the cell was read, then six bits for the sides asked about, then six for those covered. */
    private static final int READ = 1 << 12;
    private static final int BUILD_SHIFT = 13;
    private static final int LAST_BUILD = (1 << 32 - BUILD_SHIFT) - 1;

    /** Answers read alike. A note holds the build that wrote it in its upper bits, so a new build clears nothing. */
    private static final class Answers {
        private final int[] notes = new int[SPAN * SPAN * SPAN];
        private final Cell[] cells = new Cell[SPAN * SPAN * SPAN];
    }

    /** Read for a see-through layer, and so noted as deciding the shape. */
    private final Answers shaping = new Answers();
    /** Read for any other layer. */
    private final Answers others = new Answers();
    /** Those the layer asked for adds to. */
    private Answers answers = others;
    private int build;
    private int leastX;
    private int leastY;
    private int leastZ;

    ConnectedWorld(IBlockAccess world) {
        this(world, ModInterfaces.current().connections());
    }

    ConnectedWorld(IBlockAccess world, Connections connections) {
        this.world = world;
        this.connections = connections;
        rules = connections.rules();
    }

    /** Forgets every answer: the blocks read from here on are those of another build, of the cube with this lowest corner. */
    void beginCube(IBlockAccess world, int minX, int minY, int minZ) {
        this.world = world;
        rules = connections.rules();
        leastX = minX - 1;
        leastY = minY - 1;
        leastZ = minZ - 1;
        if (build == LAST_BUILD) {
            build = 0;
            Arrays.fill(shaping.notes, 0);
            Arrays.fill(others.notes, 0);
        }
        build++;
    }

    /** The generation of the rules the build at hand judges by. */
    long rulesGeneration() {
        return rules.generation();
    }

    /** Whether what is asked from here on is asked for a see-through layer. */
    void seeThrough(boolean seeThrough) {
        answers = seeThrough ? shaping : others;
    }

    /** Where a position's answers are kept, or -1 before the first build and for one too far out. */
    private int place(int x, int y, int z) {
        int dx = x - leastX;
        int dy = y - leastY;
        int dz = z - leastZ;
        return build == 0 || dx < 0 || dx >= SPAN || dy < 0 || dy >= SPAN || dz < 0 || dz >= SPAN ? -1
            : (dy * SPAN + dz) * SPAN + dx;
    }

    /** A place's note among these answers, empty if another build wrote it. */
    private int note(Answers answers, int place) {
        int note = answers.notes[place];
        return note >>> BUILD_SHIFT == build ? note : build << BUILD_SHIFT;
    }

    @Override
    public Cell at(int x, int y, int z) {
        int place = place(x, y, z);
        if (place < 0) {
            return read(x, y, z);
        }
        int note = note(answers, place);
        if ((note & READ) != 0) {
            return answers.cells[place];
        }
        Cell cell = answers == others && (note(shaping, place) & READ) != 0 ? shaping.cells[place] : read(x, y, z);
        answers.cells[place] = cell;
        answers.notes[place] = note | READ;
        return cell;
    }

    private Cell read(int x, int y, int z) {
        position.setPos(x, y, z);
        IBlockState state = world.getBlockState(position);
        return cell(state, BlockWords.get(world, position));
    }

    private Cell cell(IBlockState state, int word) {
        Int2ObjectMap<Cell> words = cells.get(state);
        Cell cell = words == null ? null : words.get(word);
        if (cell == null) {
            if (kept == MOST_CELLS) {
                cells.clear();
                words = null;
                kept = 0;
            }
            if (words == null) {
                words = new Int2ObjectOpenHashMap<>(1);
                cells.put(state, words);
            }
            Block block = state.getBlock();
            String name = names.get(block);
            if (name == null) {
                name = String.valueOf(block.getRegistryName());
                names.put(block, name);
            }
            cell = new Seen(state, word, name, connections.appears(block));
            words.put(word, cell);
            kept++;
        }
        return cell;
    }

    @Override
    public Cell shown(int x, int y, int z, int nx, int ny, int nz) {
        Cell stored = at(x, y, z);
        return ((Seen) stored).appears ? appearance(stored, x, y, z, toward(nx, ny, nz), null, null) : stored;
    }

    @Override
    public Cell shownTo(int x, int y, int z, int nx, int ny, int nz, Cell asking, int askX, int askY, int askZ) {
        Cell stored = at(x, y, z);
        return ((Seen) stored).appears ? appearance(stored, x, y, z, toward(nx, ny, nz),
            new BlockPos(askX, askY, askZ), (IBlockState) asking.state()) : stored;
    }

    private Cell appearance(Cell stored, int x, int y, int z, EnumFacing side, BlockPos asker, IBlockState askerShows) {
        IBlockState state = (IBlockState) stored.state();
        IBlockState shown = connections.shown(world, new BlockPos(x, y, z), state, side, asker, askerShows);
        if (shown instanceof IExtendedBlockState extended) {
            shown = extended.getClean();
        }
        // Where another state is shown, the word, which belongs to the stored one, says nothing of it.
        return shown == state ? stored : cell(shown, 0);
    }

    @Override
    public boolean declared(String rule) {
        return rules.get(rule) != null;
    }

    @Override
    public boolean joins(String rule, int x, int y, int z, Cell own, int otherX, int otherY, int otherZ, int nx,
        int ny, int nz) {
        Connections.Rule declared = rules.get(rule);
        if (declared == null) {
            return false;
        }
        Cell other = shownTo(otherX, otherY, otherZ, nx, ny, nz, own, x, y, z);
        return declared.joins(world, new BlockPos(x, y, z), (IBlockState) own.state(),
            new BlockPos(otherX, otherY, otherZ), (IBlockState) other.state(), toward(nx, ny, nz));
    }

    @Override
    public boolean covered(int x, int y, int z, int nx, int ny, int nz) {
        EnumFacing side = toward(nx, ny, nz);
        int place = place(x, y, z);
        if (place < 0) {
            return hidden(x, y, z, side);
        }
        int note = note(answers, place);
        int covered = 1 << side.ordinal();
        int asked = covered << 6;
        if ((note & asked) == 0) {
            int shaped = answers == others ? note(shaping, place) : 0;
            note |= (shaped & asked) != 0 ? shaped & (asked | covered)
                : hidden(x, y, z, side) ? asked | covered : asked;
            answers.notes[place] = note;
        }
        return (note & covered) != 0;
    }

    private boolean hidden(int x, int y, int z, EnumFacing side) {
        face.setPos(x, y, z);
        try {
            // The state the mesher culls by: the actual state, extended.
            IBlockState actual = world.getBlockState(face).getActualState(world, face);
            return !QuadWalk.drawsSide(actual.getBlock().getExtendedState(actual, world, face), world, face, side,
                beside);
        } catch (RuntimeException e) {
            // The neighbor's own fault: the block asking about it must still be drawn.
            if (THREW.compareAndSet(false, true)) {
                Quadrature.LOGGER.warn("Connected textures: the face test of {} at {} threw; such a face counts as"
                    + " not covered, and no further one is logged", world.getBlockState(face), face, e);
            }
            return false;
        }
    }

    /** The side a unit step points out of. */
    static EnumFacing toward(int x, int y, int z) {
        if (x != 0) {
            return x > 0 ? EnumFacing.EAST : EnumFacing.WEST;
        }
        if (y != 0) {
            return y > 0 ? EnumFacing.UP : EnumFacing.DOWN;
        }
        return z > 0 ? EnumFacing.SOUTH : EnumFacing.NORTH;
    }
}
