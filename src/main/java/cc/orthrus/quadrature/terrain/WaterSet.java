package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.frame.LateAnswer;
import cc.orthrus.quadrature.frame.GlStateMirror;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.shader.Framebuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL45;

/**
 * The water set (DISTANT 21.4): one water surface a pixel, decided by depth alone, then laid over the picture once.
 * Near water and distant water are written into it without blending, through the depth the picture has, so that the
 * nearest water fragment is the one kept, whichever writes it, and water's depth is in the frame as before. The composite then blends the
 * set's color over the picture by its alpha, under the blend the game set for its translucent pass, so that a pixel
 * with one water surface over it comes out as the sorted draw gave it.
 *
 * <p>The color holds what the translucent layer's program would have blended: the water's color lit and fogged, alpha
 * its image's, at 16 bits a channel, so that the composite repeats the sorted draw's blend from the same values.
 * Cleared to nothing each frame it is written.
 *
 * <p>The sorted translucents (glass, ice) are drawn on both sides of it ({@link #frontOpen}, DISTANT 21.8): over the
 * picture before the set is laid down, against depth without water, and over the set's own color, against depth with
 * water. The composite then mixes the two by water's cover, which is what blending them in order gives.
 *
 * <p>On unless {@code -Dquadrature.terrain.water=sorted}, which leaves water in the translucent layer's sorted draw.
 * Client thread.
 */
final class WaterSet {

    /** Whether water is written into the set and laid over the picture, rather than drawn among the translucents. */
    static final boolean ON = !"sorted".equals(System.getProperty("quadrature.terrain.water"));

    /** Whether the sorted translucents are drawn on both sides of the set's water. */
    private static final boolean GLASS = !"off".equals(System.getProperty("quadrature.terrain.waterGlass"));

    /** The texture unit the set's color is read from by the composite: above the units the game's draws use. */
    private static final int COLOR_UNIT = 8;

    private static final String VERTEX = String.join("\n",
        "#version 460 core",
        "void main() {",
        "    vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));",
        "    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);",
        "}");
    private static final String FRAGMENT = String.join("\n",
        "#version 460 core",
        "layout(binding = " + COLOR_UNIT + ") uniform sampler2D water;",
        "layout(location = 0) out vec4 result;",
        "void main() {",
        "    vec4 color = texelFetch(water, ivec2(gl_FragCoord.xy), 0);",
        "    if (color.a <= 0.0) {",
        "        discard;",
        "    }",
        "    result = color;",
        "}");

    private static final int[] SHARED = {GL30.GL_DEPTH_ATTACHMENT, GL30.GL_STENCIL_ATTACHMENT};

    private int framebuffer;
    private int color;
    private int program;
    private int emptyVertexArray;
    private int width;
    private int height;
    private int pictureFramebuffer;
    private int pictureDepth;
    private boolean pictureStencil;
    /** What the picture had for depth and for stencil when the set was made: the attachment's type and name. */
    private final int[] sharedType = new int[SHARED.length];
    private final int[] sharedName = new int[SHARED.length];
    private boolean broken;
    private long framesWritten;
    private long framesOnBothSides;
    /** The color mask in force before {@link #frontOpen}. */
    private boolean red;
    private boolean green;
    private boolean blue;
    private boolean alpha;

    private final int[] queries = new int[4];
    /** Whether the composite covered any pixel, as last heard. */
    private final LateAnswer covered = new LateAnswer(queries.length);
    private final LateAnswer.Driver driver = new LateAnswer.Driver() {
        @Override
        public boolean arrived(int place) {
            return GL15.glGetQueryObjecti(queries[place], GL15.GL_QUERY_RESULT_AVAILABLE) != 0;
        }

        @Override
        public boolean yes(int place) {
            return GL15.glGetQueryObjecti(queries[place], GL15.GL_QUERY_RESULT) != 0;
        }
    };

    /**
     * Whether this frame's sorted translucents are to be drawn on both sides of water: the set is made or can be, and
     * its composite covered a pixel when last heard of, or has not been heard of since both were last in the view.
     * False leaves them to one draw after the composite, against depth with water, which is the same picture where no
     * water is seen. Called once in each frame, before {@link #composite}.
     *
     * @param both whether both are in the view: sorted translucents, and a water writer registered or near water
     */
    boolean onBothSides(Framebuffer picture, boolean both) {
        boolean wanted = GLASS && both;
        return covered.begin(wanted, driver) && wanted && ready(picture);
    }

    /** Whether the set is made for the picture as it now is, making it where it is not. */
    private boolean ready(Framebuffer picture) {
        if (broken) {
            return false;
        }
        return framebuffer != 0 && picture.framebufferWidth == width && picture.framebufferHeight == height
            && picture.framebufferObject == pictureFramebuffer && picture.depthBuffer == pictureDepth
            && picture.isStencilEnabled() == pictureStencil || make(picture);
    }

    /**
     * After water has been written, with the set still bound: what is drawn now is blended over water's color, under
     * the blend the game set, and leaves water's cover alone, which is what the composite goes by. The set has no
     * clamp at white, and needs none: the translucent layer's colors and alphas are at most 1, so what they blend is.
     */
    void frontOpen() {
        red = GlStateMirror.colorMaskRed;
        green = GlStateMirror.colorMaskGreen;
        blue = GlStateMirror.colorMaskBlue;
        alpha = GlStateMirror.colorMaskAlpha;
        GlStateManager.enableBlend();
        GlStateManager.colorMask(red, green, blue, false);
        framesOnBothSides++;
    }

    /** Puts back the color mask {@link #frontOpen} found. */
    void frontClose() {
        GlStateManager.colorMask(red, green, blue, alpha);
    }

    /**
     * Binds the set for water to be written into it: made or made again for the picture as it now is, its color
     * cleared. False where it cannot be made; it is then never tried again, and water stays in the sorted draw.
     */
    boolean begin(Framebuffer picture) {
        if (!ready(picture)) {
            return false;
        }
        // At every use: a framebuffer the game has made anew since may have the old one's names, and what is attached
        // here would then be the deleted one's depth.
        attachShared();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GL45.glClearNamedFramebufferfv(framebuffer, GL11.GL_COLOR, 0, new float[] {0, 0, 0, 0});
        framesWritten++;
        return true;
    }

    /** Whether the set can be made: false once it could not, for the rest of the run. */
    boolean usable() {
        return !broken;
    }

    /** Binds the set again, after a writer of another's has bound something else; only between begin and end. */
    void rebind() {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
    }

    /** Puts the picture's framebuffer back, after water has been written. */
    void end(Framebuffer picture) {
        picture.bindFramebuffer(false);
    }

    /**
     * Lays the set over the picture bound: one triangle over the screen, the set's color blended by its alpha under
     * the blend state as found, with depth neither tested nor written. Leaves no program and no vertex array bound.
     * In a frame with both water and sorted translucents in the view the driver is asked whether it covered a pixel,
     * for {@link #onBothSides} in a later frame.
     */
    void composite() {
        GL45.glBindTextureUnit(COLOR_UNIT, color);
        GL20.glUseProgram(program);
        GL30.glBindVertexArray(emptyVertexArray);
        int place = covered.ask();
        if (place >= 0) {
            if (queries[0] == 0) {
                GL15.glGenQueries(queries);
            }
            GL15.glBeginQuery(GL33.GL_ANY_SAMPLES_PASSED, queries[place]);
        }
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        if (place >= 0) {
            GL15.glEndQuery(GL33.GL_ANY_SAMPLES_PASSED);
        }
        GL30.glBindVertexArray(0);
        GL20.glUseProgram(0);
    }

    /** The set's color and cover, as last written: what was laid over the picture. */
    int color() {
        return color;
    }

    /** For the log: whether the set is in use, and in how many frames it was written. */
    String describe() {
        if (!ON) {
            return "water: in the sorted draw (quadrature.terrain.water=sorted)";
        }
        if (broken) {
            return "water: the set could not be made; in the sorted draw";
        }
        return String.format("water: the set, %d by %d, written in %d frames; glass and ice at water: %s", width,
            height, framesWritten, GLASS ? "on both sides in " + framesOnBothSides + " frames"
                : "in front of it only (quadrature.terrain.waterGlass=off)");
    }

    private boolean make(Framebuffer picture) {
        release();
        if (picture.framebufferObject <= 0) {
            return refuse("the game draws the world without a framebuffer of its own");
        }
        width = picture.framebufferWidth;
        height = picture.framebufferHeight;
        pictureFramebuffer = picture.framebufferObject;
        pictureDepth = picture.depthBuffer;
        pictureStencil = picture.isStencilEnabled();
        if (program == 0) {
            program = link();
            emptyVertexArray = GL45.glCreateVertexArrays();
        }
        color = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
        GL45.glTextureStorage2D(color, 1, GL30.GL_RGBA16F, width, height);
        framebuffer = GL45.glCreateFramebuffers();
        GL45.glNamedFramebufferTexture(framebuffer, GL30.GL_COLOR_ATTACHMENT0, color, 0);
        readShared();
        attachShared();
        int status = GL45.glCheckNamedFramebufferStatus(framebuffer, GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            return refuse("its framebuffer is incomplete (" + Integer.toHexString(status) + ")");
        }
        return true;
    }

    /** Asks the driver what the picture has for depth and stencil, a renderbuffer or a texture: only when the set is made. */
    private void readShared() {
        for (int i = 0; i < SHARED.length; i++) {
            sharedType[i] = GL45.glGetNamedFramebufferAttachmentParameteri(pictureFramebuffer, SHARED[i],
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            sharedName[i] = GL45.glGetNamedFramebufferAttachmentParameteri(pictureFramebuffer, SHARED[i],
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        }
    }

    /** Attaches that to the set's framebuffer. */
    private void attachShared() {
        for (int i = 0; i < SHARED.length; i++) {
            if (sharedType[i] == GL30.GL_RENDERBUFFER) {
                GL45.glNamedFramebufferRenderbuffer(framebuffer, SHARED[i], GL30.GL_RENDERBUFFER, sharedName[i]);
            } else if (sharedType[i] == GL11.GL_TEXTURE) {
                GL45.glNamedFramebufferTexture(framebuffer, SHARED[i], sharedName[i], 0);
            }
        }
    }

    private boolean refuse(String why) {
        broken = true;
        release();
        Quadrature.LOGGER.error("The water set is off for the rest of this run, and water is drawn among the translucents: {}.",
            why);
        return false;
    }

    private void release() {
        if (framebuffer != 0) {
            GL30.glDeleteFramebuffers(framebuffer);
            framebuffer = 0;
        }
        if (color != 0) {
            GL11.glDeleteTextures(color);
            color = 0;
        }
    }

    private static int link() {
        int linked = GL20.glCreateProgram();
        int vertex = compile(GL20.GL_VERTEX_SHADER, VERTEX);
        int fragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        GL20.glAttachShader(linked, vertex);
        GL20.glAttachShader(linked, fragment);
        GL20.glLinkProgram(linked);
        if (GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Water set program: " + GL20.glGetProgramInfoLog(linked));
        }
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        return linked;
    }

    private static int compile(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
            throw new IllegalStateException("Water set shader: " + GL20.glGetShaderInfoLog(shader));
        }
        return shader;
    }
}
