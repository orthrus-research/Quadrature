package cc.orthrus.quadrature.nvidia.generator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Writes the module's {@code NgxValues} class: the numbers NGX gives each of the module's own symbols, read from the
 * headers of a DLSS SDK the builder supplies (D19), or, without an SDK, a class that reports DLSS unavailable.
 *
 * <p>The reading is strict. Every symbol must be found exactly once, as an enumerator whose value this class can
 * evaluate or as the one macro shape it knows; anything else stops the build and names what it could not read.
 *
 * <p>Arguments: {@code <the SDK's include folder> <output file>}, or {@code --stub <output file>}.
 */
public final class NgxHeaders {

    /** A symbol of the module's own, and the SDK enumerator that gives its value. */
    record Symbol(String kind, String name, String enumerator) {}

    /** The module's symbols in the order {@code NgxValues} lists them; the names are the enum constants in Ngx. */
    static final List<Symbol> SYMBOLS = List.of(
        new Symbol("Quality", "PERFORMANCE", "NVSDK_NGX_PerfQuality_Value_MaxPerf"),
        new Symbol("Quality", "BALANCED", "NVSDK_NGX_PerfQuality_Value_Balanced"),
        new Symbol("Quality", "QUALITY", "NVSDK_NGX_PerfQuality_Value_MaxQuality"),
        new Symbol("Quality", "ULTRA_PERFORMANCE", "NVSDK_NGX_PerfQuality_Value_UltraPerformance"),
        new Symbol("Quality", "DLAA", "NVSDK_NGX_PerfQuality_Value_DLAA"),
        new Symbol("Preset", "DEFAULT", "NVSDK_NGX_DLSS_Hint_Render_Preset_Default"),
        new Symbol("Preset", "J", "NVSDK_NGX_DLSS_Hint_Render_Preset_J"),
        new Symbol("Preset", "K", "NVSDK_NGX_DLSS_Hint_Render_Preset_K"),
        new Symbol("Preset", "L", "NVSDK_NGX_DLSS_Hint_Render_Preset_L"),
        new Symbol("Preset", "M", "NVSDK_NGX_DLSS_Hint_Render_Preset_M"),
        new Symbol("Flag", "MOTION_LOW_RESOLUTION", "NVSDK_NGX_DLSS_Feature_Flags_MVLowRes"),
        new Symbol("Flag", "DEPTH_INVERTED", "NVSDK_NGX_DLSS_Feature_Flags_DepthInverted"));

    static final String SUCCESS = "NVSDK_NGX_Result_Success";
    static final String FAILED_MACRO = "NVSDK_NGX_FAILED";

    private NgxHeaders() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: NgxHeaders <the DLSS SDK's include folder> <output file>, "
                + "or NgxHeaders --stub <output file>");
        }
        Path output = Path.of(args[1]);
        String source = args[0].equals("--stub") ? stub() : generated(read(Path.of(args[0])));
        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.writeString(output, source, StandardCharsets.UTF_8);
    }

    /** Every header under a folder, by its path relative to it, comments removed. */
    static Map<String, String> read(Path include) {
        if (!Files.isDirectory(include)) {
            throw new IllegalStateException("The DLSS SDK has no include folder at " + include + ".");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(include)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".h")).sorted().toList()) {
                headers.put(include.relativize(file).toString().replace('\\', '/'),
                    withoutComments(Files.readString(file, StandardCharsets.ISO_8859_1)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (headers.isEmpty()) {
            throw new IllegalStateException("The DLSS SDK's include folder " + include + " holds no headers.");
        }
        return headers;
    }

    /** The values the headers give: each symbol's, then success's and the failure test's mask and range. */
    record Values(Map<Symbol, Integer> symbols, int success, int failureMask, int failure) {}

    static Values values(Map<String, String> headers) {
        Map<String, List<Found>> enumerators = enumerators(headers);
        Map<Symbol, Integer> symbols = new LinkedHashMap<>();
        for (Symbol symbol : SYMBOLS) {
            symbols.put(symbol, single(enumerators, symbol.enumerator()));
        }
        int success = single(enumerators, SUCCESS);
        int[] failed = failedMacro(headers, enumerators);
        return new Values(symbols, success, failed[0], failed[1]);
    }

    /** One enumerator's value, which must be defined, evaluable, and the same wherever it is. */
    static int single(Map<String, List<Found>> enumerators, String name) {
        List<Found> found = enumerators.get(name);
        if (found == null) {
            throw new IllegalStateException("The DLSS SDK's headers define no " + name + ".");
        }
        if (found.size() > 1) {
            throw new IllegalStateException("The DLSS SDK's headers define " + name + " more than once: "
                + found.stream().map(Found::where).toList() + ".");
        }
        Found one = found.getFirst();
        if (one.error() != null) {
            throw new IllegalStateException("The value of " + name + " in " + one.where() + " cannot be read: " + one.error());
        }
        return one.value();
    }

    /** An enumerator where a header defines it: its value, or why it has none. */
    record Found(String where, Integer value, String error) {}

    private static final Pattern ENUM = Pattern.compile("\\benum\\s+(?:class\\s+|struct\\s+)?(\\w+\\s*)?(?::[^{;]*)?\\{([^}]*)}");
    private static final Pattern ITEM = Pattern.compile("\\s*([A-Za-z_]\\w*)\\s*(?:=\\s*(.*))?", Pattern.DOTALL);

    /** Every enumerator of every enum the headers define. */
    static Map<String, List<Found>> enumerators(Map<String, String> headers) {
        Map<String, List<Found>> all = new LinkedHashMap<>();
        for (Map.Entry<String, String> header : headers.entrySet()) {
            Matcher matcher = ENUM.matcher(header.getValue());
            while (matcher.find()) {
                String name = matcher.group(1) == null ? "an unnamed enum" : matcher.group(1).trim();
                String where = header.getKey() + " (" + name + ")";
                String body = matcher.group(2);
                // Each enumerator follows from the one before it; once one cannot be read, none after it can.
                String error = body.contains("#") ? "its enum holds a preprocessor line" : null;
                Map<String, Long> known = new LinkedHashMap<>();
                long next = 0;
                for (String item : body.split(",")) {
                    if (item.isBlank()) {
                        continue;
                    }
                    Matcher parts = ITEM.matcher(item);
                    if (!parts.matches()) {
                        error = error != null ? error : "an enumerator is written as \"" + item.trim() + "\"";
                        continue;
                    }
                    String enumerator = parts.group(1);
                    Long value = null;
                    if (error == null) {
                        try {
                            value = parts.group(2) == null ? next : new Expression(parts.group(2).trim(), known, all).value();
                            if (value < Integer.MIN_VALUE || value > 0xFFFFFFFFL) {
                                throw new IllegalStateException(parts.group(2).trim() + " does not fit in 32 bits");
                            }
                            known.put(enumerator, value);
                            next = value + 1;
                        } catch (IllegalStateException e) {
                            error = e.getMessage();
                        }
                    }
                    all.computeIfAbsent(enumerator, k -> new ArrayList<>())
                        .add(new Found(where, value == null ? null : (int) (long) value, value == null ? error : null));
                }
            }
        }
        return all;
    }

    private static final Pattern DEFINE = Pattern.compile("#\\s*define\\s+" + FAILED_MACRO + "\\s*\\(\\s*(\\w+)\\s*\\)([^\\n]*)");

    /**
     * The failure test's mask and range, from the one shape of the macro this class reads:
     * {@code (((value) & MASK) == ENUMERATOR)}.
     */
    static int[] failedMacro(Map<String, String> headers, Map<String, List<Found>> enumerators) {
        List<String> bodies = new ArrayList<>();
        String parameter = null;
        for (Map.Entry<String, String> header : headers.entrySet()) {
            Matcher matcher = DEFINE.matcher(header.getValue().replace("\\\r\n", " ").replace("\\\n", " "));
            while (matcher.find()) {
                parameter = matcher.group(1);
                bodies.add(matcher.group(2).replaceAll("\\s+", ""));
            }
        }
        if (bodies.isEmpty()) {
            throw new IllegalStateException("The DLSS SDK's headers define no " + FAILED_MACRO + "(value).");
        }
        if (bodies.size() > 1) {
            throw new IllegalStateException("The DLSS SDK's headers define " + FAILED_MACRO + " more than once.");
        }
        String p = Pattern.quote(parameter);
        Matcher shape = Pattern.compile("\\(\\(\\(" + p + "\\)&(0[xX][0-9A-Fa-f]+[uUlL]*)\\)==([A-Za-z_]\\w*)\\)")
            .matcher(bodies.getFirst());
        if (!shape.matches()) {
            throw new IllegalStateException(FAILED_MACRO + " is defined as " + bodies.getFirst()
                + ", which is not the shape (((value) & MASK) == ENUMERATOR) this build reads.");
        }
        long mask = Expression.literal(shape.group(1));
        if (mask > 0xFFFFFFFFL) {
            throw new IllegalStateException(FAILED_MACRO + "'s mask " + shape.group(1) + " does not fit in 32 bits.");
        }
        int failure = single(enumerators, shape.group(2));
        if ((failure & (int) mask) != failure) {
            throw new IllegalStateException(FAILED_MACRO + " compares against " + shape.group(2)
                + ", which has bits outside its mask.");
        }
        return new int[] {(int) mask, failure};
    }

    /**
     * An enumerator's value: integer literals, enumerators defined before it, parentheses, unary {@code - ~ +}, and
     * {@code << >> & ^ | + - *}. Anything else is refused.
     */
    static final class Expression {
        private static final Pattern TOKEN = Pattern.compile("\\s*(0[xX][0-9A-Fa-f]+[uUlL]*|[0-9]+[uUlL]*|[A-Za-z_]\\w*|<<|>>|[-+~*&^|()])");
        private final List<String> tokens = new ArrayList<>();
        private final String text;
        private final Map<String, Long> local;
        private final Map<String, List<Found>> earlier;
        private int at;

        Expression(String text, Map<String, Long> local, Map<String, List<Found>> earlier) {
            this.text = text;
            this.local = local;
            this.earlier = earlier;
            Matcher matcher = TOKEN.matcher(text);
            int end = 0;
            while (matcher.lookingAt()) {
                tokens.add(matcher.group(1));
                end = matcher.end();
                matcher.region(end, text.length());
            }
            if (!text.substring(end).isBlank()) {
                throw new IllegalStateException("\"" + text + "\" is not an expression this build reads");
            }
        }

        long value() {
            long value = or();
            if (at != tokens.size()) {
                throw new IllegalStateException("\"" + text + "\" is not an expression this build reads");
            }
            return value;
        }

        private boolean take(String token) {
            if (at < tokens.size() && tokens.get(at).equals(token)) {
                at++;
                return true;
            }
            return false;
        }

        private long or() {
            long value = xor();
            while (take("|")) {
                value |= xor();
            }
            return value;
        }

        private long xor() {
            long value = and();
            while (take("^")) {
                value ^= and();
            }
            return value;
        }

        private long and() {
            long value = shift();
            while (take("&")) {
                value &= shift();
            }
            return value;
        }

        private long shift() {
            long value = additive();
            while (true) {
                if (take("<<")) {
                    value <<= additive();
                } else if (take(">>")) {
                    value >>= additive();
                } else {
                    return value;
                }
            }
        }

        private long additive() {
            long value = multiplicative();
            while (true) {
                if (take("+")) {
                    value += multiplicative();
                } else if (take("-")) {
                    value -= multiplicative();
                } else {
                    return value;
                }
            }
        }

        private long multiplicative() {
            long value = unary();
            while (take("*")) {
                value *= unary();
            }
            return value;
        }

        private long unary() {
            if (take("-")) {
                return -unary();
            }
            if (take("~")) {
                return ~unary() & 0xFFFFFFFFL;
            }
            if (take("+")) {
                return unary();
            }
            return primary();
        }

        private long primary() {
            if (at >= tokens.size()) {
                throw new IllegalStateException("\"" + text + "\" ends too soon");
            }
            String token = tokens.get(at++);
            if (token.equals("(")) {
                long value = or();
                if (!take(")")) {
                    throw new IllegalStateException("\"" + text + "\" has an unclosed parenthesis");
                }
                return value;
            }
            if (Character.isDigit(token.charAt(0))) {
                return literal(token);
            }
            if (Character.isLetter(token.charAt(0)) || token.charAt(0) == '_') {
                if (local.containsKey(token)) {
                    return local.get(token);
                }
                List<Found> found = earlier.get(token);
                if (found != null && found.size() == 1 && found.getFirst().error() == null) {
                    return found.getFirst().value() & 0xFFFFFFFFL;
                }
                throw new IllegalStateException("\"" + text + "\" names " + token + ", which is not an enumerator defined once before it");
            }
            throw new IllegalStateException("\"" + text + "\" is not an expression this build reads");
        }

        static long literal(String token) {
            String digits = token.replaceAll("[uUlL]+$", "");
            try {
                if (digits.startsWith("0x") || digits.startsWith("0X")) {
                    return Long.parseLong(digits.substring(2), 16);
                }
                if (digits.length() > 1 && digits.startsWith("0")) {
                    return Long.parseLong(digits.substring(1), 8);
                }
                return Long.parseLong(digits);
            } catch (NumberFormatException e) {
                throw new IllegalStateException("\"" + token + "\" is not a number this build reads");
            }
        }
    }

    /** Removes block and line comments, keeping string literals. */
    static String withoutComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < text.length() && text.charAt(end) != c && text.charAt(end) != '\n') {
                    end += text.charAt(end) == '\\' ? 2 : 1;
                }
                end = Math.min(end + 1, text.length());
                out.append(text, i, end);
                i = end;
            } else if (text.startsWith("/*", i)) {
                int end = text.indexOf("*/", i + 2);
                if (end < 0) {
                    throw new IllegalStateException("A header has an unclosed comment.");
                }
                out.append(' ');
                i = end + 2;
            } else if (text.startsWith("//", i)) {
                int end = text.indexOf('\n', i);
                i = end < 0 ? text.length() : end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static final String HEADER = """
        package cc.orthrus.quadrature.nvidia;

        """;

    /** The class for a build with an SDK: every symbol's value, and NGX's success and failure test. */
    static String generated(Map<String, String> headers) {
        Values values = values(headers);
        StringBuilder out = new StringBuilder(HEADER);
        out.append("""
            /** NGX's values for the module's symbols, read from the DLSS SDK's headers by the build. Generated. */
            final class NgxValues {
                static final String UNAVAILABLE = null;

            """);
        for (String kind : List.of("Quality", "Preset", "Flag")) {
            out.append("    static int value(Ngx.").append(kind).append(" symbol) {\n");
            out.append("        return switch (symbol) {\n");
            for (Symbol symbol : SYMBOLS) {
                if (symbol.kind().equals(kind)) {
                    out.append(String.format(Locale.ROOT, "            case %s -> 0x%08X; // %s%n", symbol.name(),
                        values.symbols().get(symbol), symbol.enumerator()));
                }
            }
            out.append("        };\n    }\n\n");
        }
        out.append(String.format(Locale.ROOT, """
                /** %s. */
                static final int SUCCESS = 0x%08X;

                /** %s: the result's bits under the mask equal the failure value. */
                static boolean failed(int result) {
                    return (result & 0x%08X) == 0x%08X;
                }

                private NgxValues() {}
            }
            """, SUCCESS, values.success(), FAILED_MACRO, values.failureMask(), values.failure()));
        return out.toString();
    }

    /** The class for a build without an SDK: DLSS is unavailable, and nothing in it holds a value of NGX's. */
    static String stub() {
        return HEADER + """
            /** A build without the DLSS SDK: DLSS is unavailable. Generated. */
            final class NgxValues {
                static final String UNAVAILABLE = "This build of the NVIDIA module has no DLSS: it was built without the "
                    + "DLSS SDK (-PdlssSdk)";

                static int value(Ngx.Quality symbol) {
                    throw new IllegalStateException(UNAVAILABLE + ".");
                }

                static int value(Ngx.Preset symbol) {
                    throw new IllegalStateException(UNAVAILABLE + ".");
                }

                static int value(Ngx.Flag symbol) {
                    throw new IllegalStateException(UNAVAILABLE + ".");
                }

                static final int SUCCESS = 0;

                static boolean failed(int result) {
                    throw new IllegalStateException(UNAVAILABLE + ".");
                }

                private NgxValues() {}
            }
            """;
    }
}
