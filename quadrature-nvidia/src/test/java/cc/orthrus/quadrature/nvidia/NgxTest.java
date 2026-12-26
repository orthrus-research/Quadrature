package cc.orthrus.quadrature.nvidia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.Test;

import java.lang.foreign.MemoryLayout.PathElement;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class NgxTest {

    @Test
    void imageLayoutMatchesTheShim() {
        // ngx_shim.cpp's static_assert states the same numbers for its Image.
        assertEquals(32, Ngx.IMAGE.byteSize());
        assertEquals(0, Ngx.IMAGE.byteOffset(PathElement.groupElement("image")));
        assertEquals(8, Ngx.IMAGE.byteOffset(PathElement.groupElement("view")));
        assertEquals(16, Ngx.IMAGE.byteOffset(PathElement.groupElement("format")));
        assertEquals(20, Ngx.IMAGE.byteOffset(PathElement.groupElement("aspect")));
        assertEquals(24, Ngx.IMAGE.byteOffset(PathElement.groupElement("width")));
        assertEquals(28, Ngx.IMAGE.byteOffset(PathElement.groupElement("height")));
    }

    @Test
    void namesSplitsTheShimsList() {
        assertEquals(List.of("VK_KHR_a", "VK_NVX_b"), Ngx.names("VK_KHR_a\nVK_NVX_b\n"));
        assertEquals(List.of(), Ngx.names(""));
        assertEquals(List.of("VK_KHR_a"), Ngx.names("\nVK_KHR_a\r\n\n"));
    }

    @Test
    void presetsAreNamedByLetter() {
        assertEquals(Ngx.Preset.DEFAULT, Ngx.Preset.named("default"));
        assertEquals(Ngx.Preset.J, Ngx.Preset.named("J"));
        assertEquals(Ngx.Preset.K, Ngx.Preset.named("k"));
        assertEquals(Ngx.Preset.L, Ngx.Preset.named("L"));
        assertEquals(Ngx.Preset.M, Ngx.Preset.named(" M "));
        assertThrows(IllegalArgumentException.class, () -> Ngx.Preset.named("E"));
    }

    @Test
    void qualityModesAreNamedAsTheOptionsNameThem() {
        assertEquals(Ngx.Quality.PERFORMANCE, Ngx.Quality.named("performance"));
        assertEquals(Ngx.Quality.BALANCED, Ngx.Quality.named("balanced"));
        assertEquals(Ngx.Quality.QUALITY, Ngx.Quality.named("quality"));
        assertEquals(Ngx.Quality.ULTRA_PERFORMANCE, Ngx.Quality.named("ultraPerformance"));
        assertEquals(Ngx.Quality.DLAA, Ngx.Quality.named("DLAA"));
        assertThrows(IllegalArgumentException.class, () -> Ngx.Quality.named("ultraQuality"));
    }

    @Test
    void theScalersRatioPicksTheNearestMode() {
        assertEquals(Ngx.Quality.DLAA, Ngx.Quality.forRatio(1));
        assertEquals(Ngx.Quality.QUALITY, Ngx.Quality.forRatio(0.6666667));
        assertEquals(Ngx.Quality.QUALITY, Ngx.Quality.forRatio(0.67));
        assertEquals(Ngx.Quality.QUALITY, Ngx.Quality.forRatio(0.77));
        assertEquals(Ngx.Quality.BALANCED, Ngx.Quality.forRatio(0.58));
        assertEquals(Ngx.Quality.PERFORMANCE, Ngx.Quality.forRatio(0.5));
        assertEquals(Ngx.Quality.ULTRA_PERFORMANCE, Ngx.Quality.forRatio(0.34));
        assertThrows(IllegalArgumentException.class, () -> Ngx.Quality.forRatio(0));
        assertThrows(IllegalArgumentException.class, () -> Ngx.Quality.forRatio(1.2));
    }

    @Test
    void theFeatureAlwaysTakesMotionAtRenderResolution() {
        assertEquals(EnumSet.of(Ngx.Flag.MOTION_LOW_RESOLUTION), Ngx.Flag.feature(false));
        assertEquals(EnumSet.of(Ngx.Flag.MOTION_LOW_RESOLUTION, Ngx.Flag.DEPTH_INVERTED), Ngx.Flag.feature(true));
    }

    @Test
    void withoutTheSdkDlssIsUnavailable() {
        assumeTrue(Ngx.UNAVAILABLE != null, "This build has the DLSS SDK.");
        assertTrue(Ngx.UNAVAILABLE.contains("DLSS SDK"), Ngx.UNAVAILABLE);
        assertThrows(IllegalStateException.class, Ngx.Quality.DLAA::ngx);
        assertThrows(IllegalStateException.class, Ngx.Preset.J::ngx);
        assertThrows(IllegalStateException.class, () -> Ngx.Flag.ngx(Ngx.Flag.feature(true)));
        assertThrows(IllegalStateException.class, () -> Ngx.failed(0));
        IllegalStateException refused = assertThrows(IllegalStateException.class,
            () -> new Ngx(Path.of("build", "no-such-shim.dll"), Path.of("build"), null));
        assertTrue(refused.getMessage().contains("DLSS SDK"), refused.getMessage());
    }

    @Test
    void withTheSdkEverySymbolHasAValueOfItsOwn() {
        assumeTrue(Ngx.UNAVAILABLE == null, "This build has no DLSS SDK.");
        Set<Integer> qualities = new HashSet<>();
        for (Ngx.Quality quality : Ngx.Quality.values()) {
            assertTrue(qualities.add(quality.ngx()), quality + " shares its value");
        }
        Set<Integer> presets = new HashSet<>();
        for (Ngx.Preset preset : Ngx.Preset.values()) {
            assertTrue(presets.add(preset.ngx()), preset + " shares its value");
        }
        int flags = 0;
        for (Ngx.Flag flag : Ngx.Flag.values()) {
            int bit = Ngx.Flag.ngx(EnumSet.of(flag));
            assertEquals(1, Integer.bitCount(bit), flag + " is not one bit");
            assertEquals(0, flags & bit, flag + " shares its bit");
            flags |= bit;
        }
        assertEquals(flags, Ngx.Flag.ngx(Ngx.Flag.feature(true)));
    }

    @Test
    void withTheSdkSuccessPassesAndTheShimsRefusalsFail() {
        assumeTrue(Ngx.UNAVAILABLE == null, "This build has no DLSS SDK.");
        assertFalse(Ngx.failed(NgxValues.SUCCESS));
        // The shim's own refusals, 0xBAD10001 to 0xBAD10004 (ngx_shim.cpp), lie in NGX's failure range.
        for (int refusal = 0xBAD10001; refusal <= 0xBAD10004; refusal++) {
            assertTrue(Ngx.failed(refusal), Integer.toHexString(refusal));
        }
    }

    @Test
    void aMissingShimIsRefusedByName() {
        assumeTrue(Ngx.UNAVAILABLE == null, "This build has no DLSS SDK.");
        Path nowhere = Path.of("build", "no-such-shim.dll");
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> new Ngx(nowhere, Path.of("build"), null));
        assertTrue(refused.getMessage().contains("no-such-shim.dll"), refused.getMessage());
    }
}
