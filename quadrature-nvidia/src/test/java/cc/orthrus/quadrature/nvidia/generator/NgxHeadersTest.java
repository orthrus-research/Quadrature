package cc.orthrus.quadrature.nvidia.generator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The header reader against headers of the test's own making. Their numbers are arbitrary and none is NGX's: the
 * test holds how the reader reads, not what the SDK says.
 */
class NgxHeadersTest {

    /** Every enumerator the reader needs, in the forms headers write them, with made-up numbers. */
    private static Map<String, String> headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("a.h", NgxHeaders.withoutComments("""
            // A line comment naming NVSDK_NGX_Result_Success = 99, which the reader must not see.
            typedef enum NVSDK_NGX_PerfQuality_Value
            {
                NVSDK_NGX_PerfQuality_Value_MaxPerf = 7,
                NVSDK_NGX_PerfQuality_Value_Balanced,          /* 8 */
                NVSDK_NGX_PerfQuality_Value_MaxQuality,
                NVSDK_NGX_PerfQuality_Value_UltraPerformance = NVSDK_NGX_PerfQuality_Value_MaxPerf + 20,
                NVSDK_NGX_PerfQuality_Value_UltraQuality,
                NVSDK_NGX_PerfQuality_Value_DLAA = 0x40u,
            } NVSDK_NGX_PerfQuality_Value;

            enum NVSDK_NGX_Result
            {
                NVSDK_NGX_Result_Success = 0x2,
                NVSDK_NGX_Result_Fail = 0xF0000000,
                NVSDK_NGX_Result_FAIL_Something = NVSDK_NGX_Result_Fail | 3,
            };

            #define NVSDK_NGX_FAILED(value) (((value) & 0xFF000000) == NVSDK_NGX_Result_Fail)
            """));
        headers.put("sub/b.h", NgxHeaders.withoutComments("""
            enum NVSDK_NGX_DLSS_Hint_Render_Preset
            {
                NVSDK_NGX_DLSS_Hint_Render_Preset_Default,
                NVSDK_NGX_DLSS_Hint_Render_Preset_J = 30,
                NVSDK_NGX_DLSS_Hint_Render_Preset_K,
                NVSDK_NGX_DLSS_Hint_Render_Preset_L,
                NVSDK_NGX_DLSS_Hint_Render_Preset_M
            };
            typedef enum NVSDK_NGX_DLSS_Feature_Flags
            {
                NVSDK_NGX_DLSS_Feature_Flags_None = 0,
                NVSDK_NGX_DLSS_Feature_Flags_MVLowRes = 1 << 4,
                NVSDK_NGX_DLSS_Feature_Flags_DepthInverted = (1 << 6),
            } NVSDK_NGX_DLSS_Feature_Flags;
            """));
        return headers;
    }

    private static int value(NgxHeaders.Values values, String name) {
        return values.symbols().entrySet().stream().filter(e -> e.getKey().name().equals(name)).findFirst().orElseThrow()
            .getValue();
    }

    @Test
    void readsExplicitImplicitAndComputedEnumerators() {
        NgxHeaders.Values values = NgxHeaders.values(headers());
        assertEquals(7, value(values, "PERFORMANCE"));
        assertEquals(8, value(values, "BALANCED"));
        assertEquals(9, value(values, "QUALITY"));
        assertEquals(27, value(values, "ULTRA_PERFORMANCE"));
        assertEquals(0x40, value(values, "DLAA"));
        assertEquals(0, value(values, "DEFAULT"));
        assertEquals(30, value(values, "J"));
        assertEquals(33, value(values, "M"));
        assertEquals(1 << 4, value(values, "MOTION_LOW_RESOLUTION"));
        assertEquals(1 << 6, value(values, "DEPTH_INVERTED"));
        assertEquals(2, values.success());
        assertEquals(0xFF000000, values.failureMask());
        assertEquals(0xF0000000, values.failure());
    }

    @Test
    void theGeneratedClassMapsEverySymbol() {
        String source = NgxHeaders.generated(headers());
        assertTrue(source.contains("case PERFORMANCE -> 0x00000007;"), source);
        assertTrue(source.contains("case DEPTH_INVERTED -> 0x00000040;"), source);
        assertTrue(source.contains("return (result & 0xFF000000) == 0xF0000000;"), source);
        assertTrue(source.contains("static final String UNAVAILABLE = null;"), source);
    }

    @Test
    void theStubHoldsNoNumbersAndReportsDlssUnavailable() {
        String stub = NgxHeaders.stub();
        assertTrue(stub.contains("DLSS SDK (-PdlssSdk)"), stub);
        assertFalse(stub.matches("(?s).*0x[0-9A-Fa-f].*"), stub);
        assertFalse(stub.contains("NVSDK"), stub);
    }

    private static String refusal(Map<String, String> headers) {
        return assertThrows(IllegalStateException.class, () -> NgxHeaders.values(headers)).getMessage();
    }

    @Test
    void aMissingEnumeratorStopsTheBuildByName() {
        Map<String, String> headers = headers();
        headers.put("sub/b.h", headers.get("sub/b.h").replace("NVSDK_NGX_DLSS_Hint_Render_Preset_M", "OTHER_M"));
        assertTrue(refusal(headers).contains("NVSDK_NGX_DLSS_Hint_Render_Preset_M"));
    }

    @Test
    void anEnumeratorDefinedTwiceStopsTheBuild() {
        Map<String, String> headers = headers();
        headers.put("c.h", "enum Again { NVSDK_NGX_Result_Success = 2 };");
        assertTrue(refusal(headers).contains("more than once"));
    }

    @Test
    void anExpressionItCannotReadStopsTheBuild() {
        Map<String, String> headers = headers();
        headers.put("sub/b.h", headers.get("sub/b.h").replace("= 1 << 4", "= sizeof(int) << 4"));
        String refusal = refusal(headers);
        assertTrue(refusal.contains("NVSDK_NGX_DLSS_Feature_Flags_MVLowRes") && refusal.contains("sizeof"), refusal);
    }

    @Test
    void anEnumeratorAfterAnUnreadableOneIsNotGuessed() {
        Map<String, String> headers = headers();
        headers.put("sub/b.h", headers.get("sub/b.h").replace("Preset_J = 30", "Preset_J = (int) 30"));
        assertTrue(refusal(headers).contains("NVSDK_NGX_DLSS_Hint_Render_Preset_J"));
        headers.put("sub/b.h", headers.get("sub/b.h").replace("Preset_J = (int) 30", "Preset_J = 30"));
        headers.put("sub/b.h", headers.get("sub/b.h").replace("Preset_Default,", "Preset_Default = cast(1),"));
        assertTrue(refusal(headers).contains("NVSDK_NGX_DLSS_Hint_Render_Preset_Default"));
    }

    @Test
    void aPreprocessorLineInAnEnumStopsTheBuild() {
        Map<String, String> headers = headers();
        headers.put("sub/b.h", headers.get("sub/b.h").replace("NVSDK_NGX_DLSS_Hint_Render_Preset_K,",
            "#if X\nNVSDK_NGX_DLSS_Hint_Render_Preset_K,\n#endif\n"));
        assertTrue(refusal(headers).contains("preprocessor"));
    }

    @Test
    void aFailureTestOfAnotherShapeStopsTheBuild() {
        Map<String, String> headers = headers();
        headers.put("a.h", headers.get("a.h").replace("(((value) & 0xFF000000) == NVSDK_NGX_Result_Fail)",
            "((value) < 0)"));
        assertTrue(refusal(headers).contains("not the shape"));
        headers.put("a.h", headers.get("a.h").replaceAll("#define NVSDK_NGX_FAILED[^\\n]*", ""));
        assertTrue(refusal(headers).contains("NVSDK_NGX_FAILED"));
    }

    @Test
    void aFailureTestContinuedOverLinesIsRead() {
        Map<String, String> headers = headers();
        headers.put("a.h", headers.get("a.h").replace("(((value) & 0xFF000000) == NVSDK_NGX_Result_Fail)",
            "\\\n    (((value) & 0xFF000000) \\\n == NVSDK_NGX_Result_Fail)"));
        assertEquals(0xFF000000, NgxHeaders.values(headers).failureMask());
    }

    @Test
    void readsAFolderAndRefusesOneWithoutHeaders(@TempDir Path folder) throws IOException {
        assertThrows(IllegalStateException.class, () -> NgxHeaders.read(folder.resolve("include")));
        Files.createDirectories(folder.resolve("include"));
        assertThrows(IllegalStateException.class, () -> NgxHeaders.read(folder.resolve("include")));
        Files.createDirectories(folder.resolve("include/sub"));
        for (Map.Entry<String, String> header : headers().entrySet()) {
            Files.writeString(folder.resolve("include").resolve(header.getKey()), header.getValue());
        }
        assertEquals(0x40, value(NgxHeaders.values(NgxHeaders.read(folder.resolve("include"))), "DLAA"));
    }

    @Test
    void commentsAreRemovedButStringsKept() {
        assertEquals("a   b\nc \"/* kept */\"", NgxHeaders.withoutComments("a /* x */ b// y\nc \"/* kept */\""));
    }
}
