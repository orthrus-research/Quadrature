package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.CtmSection;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.SectionReader;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;

/**
 * A texture's connected entries, read from the resource packs. The section is read from the mcmeta's text, since the
 * game's own reading of a section wants a serializer registered for it and takes no list.
 */
final class ConnectedArt {

    private ConnectedArt() {
    }

    /** A mcmeta that holds a section, not looked into. */
    record Section(String file, Map<?, ?> mcmeta) {

        /** Whether it is read as the older format: it has a {@code ctm} section and none of our own, which wins. */
        boolean ctm() {
            return !mcmeta.containsKey(SectionReader.SECTION);
        }
    }

    /**
     * The usable entries of a texture, or none where it has no section.
     *
     * @param png the texture's file, such as {@code mymod:textures/blocks/panel.png}
     */
    static List<ConnectedEntry> read(IResourceManager resources, ResourceLocation png, SectionReader.Blocks blocks,
        SectionReader.Rules rules, Consumer<String> log) throws IOException {
        Section section = find(resources, png, log);
        return section == null ? List.of() : read(resources, section, plain(resources, png), blocks, rules, log);
    }

    /** The mcmeta the game pairs with a texture, if it holds a section of either format, else null. No image is decoded. */
    static Section find(IResourceManager resources, ResourceLocation png, Consumer<String> log) throws IOException {
        try (IResource resource = resources.getResource(png)) {
            // The game pairs a PNG with the topmost mcmeta of all the packs, and only if that pack is at or above the
            // PNG's own. So where a mcmeta is paired at all, asking for the mcmeta by name finds that same file.
            if (!resource.hasMetadata()) {
                return null;
            }
        }
        ResourceLocation name = new ResourceLocation(png.getNamespace(), png.getPath() + ".mcmeta");
        Object mcmeta;
        try (IResource resource = resources.getResource(name);
            Reader text = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
            // Parsed by the call the game reads a mcmeta with, so what it accepts, such as comments, is accepted here.
            mcmeta = new Gson().fromJson(JsonParser.parseReader(text), Object.class);
        } catch (JsonParseException | NumberFormatException e) {
            log.accept(name + ": not read: " + e.getMessage());
            return null;
        }
        return mcmeta instanceof Map<?, ?> map
            && (map.containsKey(SectionReader.SECTION) || map.containsKey(CtmSection.SECTION))
            ? new Section(name.toString(), map) : null;
    }

    /** A texture's own pixels. */
    static Pixels plain(IResourceManager resources, ResourceLocation png) throws IOException {
        try (IResource resource = resources.getResource(png)) {
            return pixels(resource.getInputStream());
        }
    }

    /**
     * The {@code animation} section of a texture, read as the game reads it, or null if it has none. Frames are
     * stacked downward, and the game treats a square texture's section as one frame.
     */
    static AnimationMetadataSection animation(IResourceManager resources, ResourceLocation png) throws IOException {
        try (IResource resource = resources.getResource(png)) {
            return resource.getMetadata("animation");
        }
    }

    /** A section's usable entries, their tiles composed. */
    static List<ConnectedEntry> read(IResourceManager resources, Section section, Pixels plain,
        SectionReader.Blocks blocks, SectionReader.Rules rules, Consumer<String> log) {
        // Entries share pictures, and a refused entry counts nothing against the limits, so each is decoded once.
        Map<String, Pixels> loaded = new HashMap<>();
        return SectionReader.read(section.file(), section.mcmeta(), plain,
            texture -> loaded.computeIfAbsent(texture, name -> load(resources, name)), blocks, rules, log);
    }

    /**
     * The entry a {@code ctm} section stands for, its tiles composed.
     *
     * @throws IllegalArgumentException if the sheet cannot be read or does not fit
     */
    static ConnectedEntry read(IResourceManager resources, CtmSection section, Pixels plain, int frames,
        SectionReader.Blocks blocks) {
        return section.entry(plain, frames, texture -> load(resources, texture), blocks);
    }

    /** A texture a section names, {@code ns:path} under {@code textures/}, or null if no pack has it. */
    private static Pixels load(IResourceManager resources, String name) {
        ResourceLocation location = new ResourceLocation(name);
        ResourceLocation png = new ResourceLocation(location.getNamespace(), "textures/" + location.getPath() + ".png");
        try (IResource resource = resources.getResource(png)) {
            return pixels(resource.getInputStream());
        } catch (IOException e) {
            return null;
        }
    }

    private static Pixels pixels(InputStream stream) throws IOException {
        BufferedImage image = ImageIO.read(stream);
        if (image == null) {
            throw new IOException("Not an image");
        }
        int width = image.getWidth();
        int height = image.getHeight();
        return new Pixels(width, height, image.getRGB(0, 0, width, height, null, 0, width));
    }
}
