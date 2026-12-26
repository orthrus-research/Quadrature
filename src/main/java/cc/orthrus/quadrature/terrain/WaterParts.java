package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.frame.GlStateMirror;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;

/**
 * The game's second entity pass (Forge's render pass 1: see-through parts of block entities and entities) behind, in
 * front of and inside the water set's surface (DISTANT 21.7).
 *
 * <p>Water's depth is in the frame before that pass, so what the pass draws behind water fails the depth test. Water
 * is laid over a pixel by one blend, {@code (1 - a) * under + a * water}, and every blend of the fixed pipeline is of
 * the first degree in what lies under it. So a pixel that has parts behind water and parts in front of it is
 * {@code (1 - a) * all(scene) + a * front(water)}: the whole pass drawn over the scene without water, against depth
 * without water, and the pass drawn over water's own color, against depth with water, mixed by water's cover. The
 * pass is drawn twice, each time as the mod wrote it, and no part is blended twice over the same thing.
 *
 * <p>In a frame with both water and such parts: the picture and its depth are copied before water is written
 * ({@link #before}); the sorted translucents are drawn over that copy too; before the pass the picture is taken apart
 * into the scene without water and water's side of it, what was laid over the picture since staying with water's
 * side; the pass is drawn over each, the picture's own framebuffer given the other attachments, so that a renderer
 * that binds the game's framebuffer again still draws where it should; and the two are mixed into the picture. The
 * depth left is the second draw's, the one there was before. A pixel no part touches comes back as it was.
 *
 * <p>The scene without water is held in the picture's own format, so where water covers nothing the first draw is the
 * one there would have been, cut off at white and black by every blend as the picture is, and the mix takes it alone.
 * Water's side holds 16-bit floats: divided by a small cover it needs the finer steps, and what lies over it already
 * may pass white. What the second draw's shaders put out is still cut to 0..1, as for the picture.
 *
 * <p>At a pixel with water the mix differs from one draw over the finished picture where a blend passes white or black,
 * since the picture is cut off at every blend, the scene without water at other points and water's side not at all.
 * A glow before water over a bright floor is cut off over the scene without water and comes out too dark, by up to 64
 * levels of 255; DISTANT 21.7 lists the other cases.
 *
 * <p>On unless {@code -Dquadrature.terrain.waterParts=off}. Block entities and entities of the classes named in
 * {@code quadrature.terrain.waterParts.once} are drawn once, after the mix and against depth with water. Client thread.
 */
final class WaterParts {

    /** Whether the pass is drawn on both sides of water. Read each frame. */
    private static boolean on = !"off".equals(System.getProperty("quadrature.terrain.waterParts"));

    private static final Set<String> ONCE = Arrays.stream(
        System.getProperty("quadrature.terrain.waterParts.once", "").split(",")).map(String::trim)
        .filter(name -> !name.isEmpty()).collect(Collectors.toUnmodifiableSet());

    private static final int WATER_UNIT = 8;
    private static final int OTHER_UNIT = 9;
    private static final int GROUP = 8;

    private static final String SPLIT = String.join("\n",
        "#version 460 core",
        "layout(local_size_x = " + GROUP + ", local_size_y = " + GROUP + ") in;",
        "layout(binding = " + WATER_UNIT + ") uniform sampler2D water;",
        "layout(binding = " + OTHER_UNIT + ") uniform sampler2D picture;",
        "layout(binding = 0, rgba8) uniform restrict image2D bare;",
        "layout(binding = 1, rgba16f) uniform restrict writeonly image2D waterSide;",
        "void main() {",
        "    ivec2 at = ivec2(gl_GlobalInvocationID.xy);",
        "    if (any(greaterThanEqual(at, imageSize(bare)))) {",
        "        return;",
        "    }",
        "    vec4 now = texelFetch(picture, at, 0);",
        "    float cover = texelFetch(water, at, 0).a;",
        "    if (cover <= 0.0) {",
        "        imageStore(bare, at, now);",
        "        imageStore(waterSide, at, now);",
        "        return;",
        "    }",
        "    vec3 under = imageLoad(bare, at).rgb;",
        "    cover = min(cover, 1.0);",
        "    imageStore(waterSide, at, vec4((now.rgb - (1.0 - cover) * under) / cover, now.a));",
        "    imageStore(bare, at, vec4(under, now.a));",
        "}");
    private static final String MIX = String.join("\n",
        "#version 460 core",
        "layout(local_size_x = " + GROUP + ", local_size_y = " + GROUP + ") in;",
        "layout(binding = " + WATER_UNIT + ") uniform sampler2D water;",
        "layout(binding = " + OTHER_UNIT + ") uniform sampler2D waterSide;",
        "layout(binding = 0, rgba8) uniform restrict readonly image2D bare;",
        "layout(binding = 1, rgba8) uniform restrict writeonly image2D picture;",
        "void main() {",
        "    ivec2 at = ivec2(gl_GlobalInvocationID.xy);",
        "    if (any(greaterThanEqual(at, imageSize(picture)))) {",
        "        return;",
        "    }",
        "    float cover = min(texelFetch(water, at, 0).a, 1.0);",
        "    vec4 under = imageLoad(bare, at);",
        "    if (cover <= 0.0) {",
        "        imageStore(picture, at, under);",
        "        return;",
        "    }",
        "    imageStore(picture, at, vec4(mix(under.rgb, texelFetch(waterSide, at, 0).rgb, cover), under.a));",
        "}");

    /** The world pass in which the first entity pass met a part of the second in the view. */
    private static long partsFrame = -1;
    /** While the pass is drawn: 0 as ever, 1 over the scene without water, 2 over water's side. */
    private static int drawing;
    private static final List<Object> held = new ArrayList<>();

    private int bare;
    private int bareDepth;
    private int waterSide;
    private int bareFramebuffer;
    private int splitProgram;
    private int mixProgram;
    private int width;
    private int height;
    private int pictureFramebuffer;
    private int pictureTexture;
    private int pictureDepth;
    private boolean pictureStencil;
    private boolean stencil;
    private boolean broken;
    private boolean taken;
    private long framesDrawn;

    private static final int QUERIES = 4;
    private final int[] queries = new int[QUERIES];
    private final boolean[] asked = new boolean[QUERIES];
    private int query;
    private boolean asking;
    /** Whether water covered any pixel at the last answer; true where there is none to go by. */
    private boolean waterSeen = true;

    /** Whether the first entity pass should look for parts of the second. */
    static boolean looks() {
        return on && partsFrame != TerrainHook.frame();
    }

    /** The first entity pass met something in the view that the second will draw. */
    static void met() {
        partsFrame = TerrainHook.frame();
    }

    /**
     * Whether an entity or block entity is left out of the draw under way because its class is to be drawn once; it is
     * then drawn after the mix. A block entity whose renderer fills the game's shared batch is not: the batch is drawn
     * with the rest of the pass.
     */
    static boolean holdsBack(Object part) {
        if (drawing == 0 || ONCE.isEmpty() || !ONCE.contains(part.getClass().getName())) {
            return false;
        }
        if (part instanceof TileEntity && ((TileEntity) part).hasFastRenderer()) {
            return false;
        }
        if (drawing == 1) {
            held.add(part);
        }
        return true;
    }

    /** A new translucent pass: nothing has been kept of it. */
    void reset() {
        written();
        taken = false;
    }

    /**
     * Before water is written: keeps the picture and its depth where parts are in view and water was, and has the
     * driver say whether the water about to be written covers a pixel.
     */
    void before(Framebuffer picture, boolean water) {
        if (!on || broken || !water || partsFrame != TerrainHook.frame()) {
            forget();
            return;
        }
        read();
        if (waterSeen) {
            if (!matches(picture) && !make(picture)) {
                return;
            }
            // At every use: the names may be those of a framebuffer the game has made anew since, and what was attached
            // here would then be the deleted one's.
            attachDepth(bareFramebuffer, pictureDepth);
            GL45.glBlitNamedFramebuffer(pictureFramebuffer, bareFramebuffer, 0, 0, width, height, 0, 0, width, height,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            GL43.glCopyImageSubData(pictureDepth, GL30.GL_RENDERBUFFER, 0, 0, 0, 0,
                bareDepth, GL30.GL_RENDERBUFFER, 0, 0, 0, 0, width, height, 1);
            taken = true;
        }
        if (queries[0] == 0) {
            GL15.glGenQueries(queries);
        }
        if (!asked[query]) {
            GL15.glBeginQuery(GL43.GL_ANY_SAMPLES_PASSED_CONSERVATIVE, queries[query]);
            asking = true;
        }
    }

    /** After water has been written, before it is laid over the picture. */
    void written() {
        if (asking) {
            GL15.glEndQuery(GL43.GL_ANY_SAMPLES_PASSED_CONSERVATIVE);
            asked[query] = true;
            query = (query + 1) % QUERIES;
            asking = false;
        }
    }

    /** Whether the scene without water is kept this frame, for the sorted translucents to be drawn over it too. */
    boolean taken() {
        return taken;
    }

    /** Binds the scene without water, with the picture's depth, water in it. */
    void bindBare() {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bareFramebuffer);
    }

    /**
     * The game's second entity pass: on both sides of water where the scene without water was kept, else as it is.
     * {@code viewport} is the one in force when water was written.
     */
    void draw(Runnable pass, int water, int[] viewport, float partialTicks) {
        if (!taken) {
            pass.run();
            return;
        }
        taken = false;
        Framebuffer picture = Minecraft.getMinecraft().getFramebuffer();
        if (!matches(picture)) {
            pass.run();
            return;
        }
        boolean fog = GlStateMirror.fog;
        boolean red = GlStateMirror.colorMaskRed;
        boolean green = GlStateMirror.colorMaskGreen;
        boolean blue = GlStateMirror.colorMaskBlue;
        boolean alpha = GlStateMirror.colorMaskAlpha;
        Runnable gameState = () -> {
            gameState(fog, viewport);
            GlStateManager.colorMask(red, green, blue, alpha);
        };
        GL20.glUseProgram(splitProgram);
        GL45.glBindTextureUnit(WATER_UNIT, water);
        GL45.glBindTextureUnit(OTHER_UNIT, picture.framebufferTexture);
        GL42.glBindImageTexture(0, bare, 0, false, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
        GL42.glBindImageTexture(1, waterSide, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
        dispatch();
        boolean whole = false;
        try {
            attachDepth(pictureFramebuffer, bareDepth);
            GL45.glNamedFramebufferTexture(pictureFramebuffer, GL30.GL_COLOR_ATTACHMENT0, bare, 0);
            picture.bindFramebuffer(false);
            drawing = 1;
            pass.run();
            attachDepth(pictureFramebuffer, pictureDepth);
            GL45.glNamedFramebufferTexture(pictureFramebuffer, GL30.GL_COLOR_ATTACHMENT0, waterSide, 0);
            picture.bindFramebuffer(false);
            gameState.run();
            GL30.glClampColor(GL30.GL_CLAMP_FRAGMENT_COLOR, GL11.GL_TRUE);
            drawing = 2;
            pass.run();
            whole = true;
        } finally {
            drawing = 0;
            if (!whole) {
                held.clear();
            }
            GL30.glClampColor(GL30.GL_CLAMP_FRAGMENT_COLOR, GL30.GL_FIXED_ONLY);
            attachDepth(pictureFramebuffer, pictureDepth);
            GL45.glNamedFramebufferTexture(pictureFramebuffer, GL30.GL_COLOR_ATTACHMENT0, picture.framebufferTexture, 0);
            picture.bindFramebuffer(false);
        }
        GL20.glUseProgram(mixProgram);
        GL45.glBindTextureUnit(WATER_UNIT, water);
        GL45.glBindTextureUnit(OTHER_UNIT, waterSide);
        GL42.glBindImageTexture(0, bare, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
        GL42.glBindImageTexture(1, picture.framebufferTexture, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
        dispatch();
        framesDrawn++;
        if (!held.isEmpty()) {
            gameState.run();
            drawHeld(partialTicks);
        }
    }

    /** For the log. */
    String describe() {
        if (!on) {
            return "parts at water: in front of it only (quadrature.terrain.waterParts=off)";
        }
        return broken ? "parts at water: in front of it only, the targets could not be made"
            : String.format("parts at water: on both sides in %d frames", framesDrawn);
    }

    private static void drawHeld(float partialTicks) {
        Minecraft minecraft = Minecraft.getMinecraft();
        minecraft.entityRenderer.enableLightmap();
        try {
            for (Object part : held) {
                if (part instanceof TileEntity) {
                    TileEntityRendererDispatcher.instance.render((TileEntity) part, partialTicks, -1);
                } else {
                    minecraft.getRenderManager().renderEntityStatic((Entity) part, partialTicks, false);
                }
            }
        } finally {
            held.clear();
            minecraft.entityRenderer.disableLightmap();
        }
    }

    /**
     * The state the game sets before its second entity pass, but for the color mask, whatever the first draw of it
     * left. Set through the game's cache where it keeps one: a renderer that changes that state past the cache leaves
     * it changed here as it does for the rest of its own pass.
     */
    private static void gameState(boolean fog, int[] viewport) {
        OpenGlHelper.glUseProgram(0);
        GlStateManager.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.enableTexture2D();
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.enableDepth();
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.depthMask(false);
        GlStateManager.enableCull();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.1f);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        if (fog) {
            GlStateManager.enableFog();
        } else {
            GlStateManager.disableFog();
        }
        RenderHelper.enableStandardItemLighting();
        Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
    }

    /** Runs the bound program over the picture, and puts back the image units and the program. */
    private void dispatch() {
        GL43.glDispatchCompute((width + GROUP - 1) / GROUP, (height + GROUP - 1) / GROUP, 1);
        GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT
            | GL42.GL_FRAMEBUFFER_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
        GL42.glBindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
        GL45.glBindTextureUnit(OTHER_UNIT, 0);
        GL20.glUseProgram(0);
    }

    /** Gives a framebuffer this renderbuffer for depth, and for stencil where the picture has one. */
    private void attachDepth(int framebuffer, int renderbuffer) {
        GL45.glNamedFramebufferRenderbuffer(framebuffer, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, renderbuffer);
        if (stencil) {
            GL45.glNamedFramebufferRenderbuffer(framebuffer, GL30.GL_STENCIL_ATTACHMENT, GL30.GL_RENDERBUFFER,
                renderbuffer);
        }
    }

    /** Takes the answers that have arrived, never waiting for one. */
    private void read() {
        for (int i = 0; i < QUERIES; i++) {
            int at = (query + i) % QUERIES;
            if (asked[at] && GL15.glGetQueryObjecti(queries[at], GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
                waterSeen = GL15.glGetQueryObjecti(queries[at], GL15.GL_QUERY_RESULT) != 0;
                asked[at] = false;
            }
        }
    }

    /** With no part in view nothing is asked, and an old answer says nothing of the frame parts come back in. */
    private void forget() {
        waterSeen = true;
        Arrays.fill(asked, false);
    }

    private boolean matches(Framebuffer picture) {
        return bare != 0 && picture.framebufferWidth == width && picture.framebufferHeight == height
            && picture.framebufferObject == pictureFramebuffer && picture.framebufferTexture == pictureTexture
            && picture.depthBuffer == pictureDepth && picture.isStencilEnabled() == pictureStencil;
    }

    private boolean make(Framebuffer picture) {
        release();
        width = picture.framebufferWidth;
        height = picture.framebufferHeight;
        pictureFramebuffer = picture.framebufferObject;
        pictureTexture = picture.framebufferTexture;
        pictureDepth = picture.depthBuffer;
        pictureStencil = picture.isStencilEnabled();
        if (pictureFramebuffer <= 0 || pictureDepth <= 0 || attached(GL30.GL_DEPTH_ATTACHMENT) != pictureDepth) {
            return refuse("the picture's depth is not a renderbuffer of its own");
        }
        stencil = attached(GL30.GL_STENCIL_ATTACHMENT) == pictureDepth;
        int format = GL45.glGetTextureLevelParameteri(picture.framebufferTexture, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        if (format != GL11.GL_RGBA8) {
            return refuse("the picture's format is " + Integer.toHexString(format));
        }
        try {
            if (splitProgram == 0) {
                splitProgram = link(SPLIT);
                mixProgram = link(MIX);
            }
        } catch (IllegalStateException failure) {
            return refuse(failure.getMessage());
        }
        bare = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
        GL45.glTextureStorage2D(bare, 1, GL11.GL_RGBA8, width, height);
        waterSide = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
        GL45.glTextureStorage2D(waterSide, 1, GL30.GL_RGBA16F, width, height);
        for (int texture : new int[] {bare, waterSide}) {
            GL45.glTextureParameteri(texture, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL45.glTextureParameteri(texture, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        }
        bareDepth = GL45.glCreateRenderbuffers();
        GL45.glNamedRenderbufferStorage(bareDepth,
            GL45.glGetNamedRenderbufferParameteri(pictureDepth, GL30.GL_RENDERBUFFER_INTERNAL_FORMAT), width, height);
        bareFramebuffer = GL45.glCreateFramebuffers();
        GL45.glNamedFramebufferTexture(bareFramebuffer, GL30.GL_COLOR_ATTACHMENT0, bare, 0);
        attachDepth(bareFramebuffer, pictureDepth);
        int status = GL45.glCheckNamedFramebufferStatus(bareFramebuffer, GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            return refuse("a framebuffer is incomplete (" + Integer.toHexString(status) + ")");
        }
        return true;
    }

    /** The renderbuffer the picture's framebuffer has at an attachment, or 0. */
    private int attached(int attachment) {
        return GL45.glGetNamedFramebufferAttachmentParameteri(pictureFramebuffer, attachment,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) != GL30.GL_RENDERBUFFER ? 0
            : GL45.glGetNamedFramebufferAttachmentParameteri(pictureFramebuffer, attachment,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
    }

    private boolean refuse(String why) {
        broken = true;
        release();
        Quadrature.LOGGER.error("See-through parts are drawn in front of water only for the rest of this run: {}.", why);
        return false;
    }

    private void release() {
        if (bareFramebuffer != 0) {
            GL30.glDeleteFramebuffers(bareFramebuffer);
            bareFramebuffer = 0;
        }
        if (bareDepth != 0) {
            GL30.glDeleteRenderbuffers(bareDepth);
            bareDepth = 0;
        }
        if (bare != 0) {
            GL11.glDeleteTextures(bare);
            GL11.glDeleteTextures(waterSide);
            bare = 0;
            waterSide = 0;
        }
    }

    private static int link(String source) {
        int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
            throw new IllegalStateException("shader: " + GL20.glGetShaderInfoLog(shader));
        }
        int linked = GL20.glCreateProgram();
        GL20.glAttachShader(linked, shader);
        GL20.glLinkProgram(linked);
        GL20.glDeleteShader(shader);
        if (GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("program: " + GL20.glGetProgramInfoLog(linked));
        }
        return linked;
    }
}
