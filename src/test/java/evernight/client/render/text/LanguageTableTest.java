package evernight.client.render.text;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Resource level checks for {@code en_us.json} and {@code zh_cn.json}.
 *
 * <p>Runs as part of {@code gradlew test} / {@code gradlew build}, so a broken language table fails
 * the build. It replaced the former {@code check-lang.py} script and covers the whole rule set: JSON
 * shape, duplicate keys, the twelve key sections, key set and section order parity, empty values,
 * angle tags, stray backslashes, verbatim English copies, placeholder arity (including the reviewed
 * Chinese plural suffix omissions) and keys referenced from Java that are missing from the table.
 *
 * <p>Because most display keys are built at runtime from identifiers, literal {@code Translations.*}
 * calls alone cannot catch a forgotten label. Additional checks therefore scan declarations: every
 * module name, setting label, {@code NamedEntry} enum value, built-in category and built-in sound
 * needs its {@code names.*} key in both tables.
 */
class LanguageTableTest {
    private static final String REPOSITORY_ROOT_MARKER =
            "src/main/resources/assets/evernight/lang";

    /** Section prefixes, in the order the table lists them. */
    private static final List<String> SECTIONS = List.of(
            "evernight.descriptions.modules",
            "evernight.descriptions.settings",
            "evernight.names.modules",
            "evernight.names.settings",
            "evernight.names.sounds",
            "evernight.names.values",
            "evernight.names.categories",
            "evernight.names.panels",
            "evernight.ui",
            "evernight.ui.chat",
            "evernight.ui.modules",
            "evernight.ui.commands");
    /** Vanilla keys may coexist because Minecraft reads the same files for keybinds. */
    private static final List<String> VANILLA_PREFIXES = List.of("key.", "category.");
    /** Conversion specifiers only; width and precision do not matter. */
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
            "%(?:(\\d+)\\$)?[-#+0,(<]*\\d*(?:\\.\\d+)?([sSdfxXoberaAcCeEgGtTn%])");
    private static final Pattern ANGLE_TAG_PATTERN =
            Pattern.compile("<([A-Za-z_][A-Za-z0-9_]*)>");
    private static final Pattern WORD_PATTERN = Pattern.compile("[A-Za-z]{3,}\\s+[A-Za-z]{2,}");
    /**
     * {@code Translations.<method>("literal", ...)} calls whose first argument is a literal key
     * fragment; dynamic concatenations are skipped by {@link #resolveKey}.
     */
    private static final Pattern TRANSLATION_CALL_PATTERN = Pattern.compile(
            "Translations\\.(ui|format|module|setting|value|category|panel|sound|moduleDescription"
                    + "|get|find)\\(\\s*\"([^\"]*)\"");
    /** Full client-owned keys passed to {@code LocalizedNames.clientChinese}. */
    private static final Pattern CLIENT_CHINESE_PATTERN =
            Pattern.compile("clientChinese\\(\\s*\"(evernight\\.[^\"]+)\"");
    private static final Map<String, String> KEY_PREFIXES = Map.ofEntries(
            Map.entry("ui", "evernight.ui."),
            Map.entry("format", "evernight.ui."),
            Map.entry("module", "evernight.names.modules."),
            Map.entry("setting", "evernight.names.settings."),
            Map.entry("value", "evernight.names.values."),
            Map.entry("category", "evernight.names.categories."),
            Map.entry("panel", "evernight.names.panels."),
            Map.entry("sound", "evernight.names.sounds."),
            Map.entry("moduleDescription", "evernight.descriptions.modules."));
    /** A class that extends some {@code *Module} base class declares a module. */
    private static final Pattern MODULE_EXTENSION_PATTERN =
            Pattern.compile("\\bextends\\s+[\\w.]*Module\\b");
    /** First literal constructor argument of a module, e.g. {@code super("AimAssist", ...)}. */
    private static final Pattern SUPER_LITERAL_PATTERN =
            Pattern.compile("super\\(\\s*\\(?\\s*\"([^\"]+)\"");
    /** A fresh setting; the name is a literal or a same-file variable resolved separately. */
    private static final Pattern SETTING_CREATION_PATTERN = Pattern.compile(
            "new\\s+(\\w+Setting)\\s*(?:<[^()]*>)?\\s*\\(\\s*\\(?\\s*(?:\"([^\"]*)\"|([A-Za-z_]\\w*))");
    /** {@code String name = "value";} used to name settings, including {@code static final} fields. */
    private static final Pattern STRING_ASSIGNMENT_PATTERN =
            Pattern.compile("\\b(?:String|var)\\b\\s+(\\w+)\\s*=\\s*\\(?\\s*\"([^\"]*)\"");
    /** Settings created by helpers such as MultiTask's {@code registerModuleSetting(X.class, "Name")}. */
    private static final Pattern MODULE_SETTING_PATTERN =
            Pattern.compile("registerModuleSetting\\s*\\(\\s*[\\w.]+\\.class\\s*,\\s*\"([^\"]+)\"");
    /** Built-in categories: {@code new ModuleCategory("Combat")}. */
    private static final Pattern CATEGORY_CREATION_PATTERN =
            Pattern.compile("new\\s+ModuleCategory\\(\\s*\"([^\"]+)\"");
    /** Every enum declaration, keeping the header (to spot {@code NamedEntry}) and the body start. */
    private static final Pattern ENUM_DECLARATION_PATTERN =
            Pattern.compile("\\benum\\s+(\\w+)([^{]*)\\{");
    /** A constant identifier at the start of an enum constant segment. */
    private static final Pattern ENUM_CONSTANT_PATTERN =
            Pattern.compile("^\\s*([A-Z][A-Z0-9_]*)\\b");
    /**
     * NamedEntry enums that hold command argument names instead of labels and are never rendered,
     * so they intentionally have no {@code names.values} entry.
     */
    private static final Set<String> UNRENDERED_ENUMS = Set.of("ClickAction");
    /** {@code LanguageTable} only turns these two tags into colors. */
    private static final Set<String> SUPPORTED_TAGS = Set.of("red", "yellow");
    /** Common color names that are easy to assume support but stay literal text. */
    private static final Set<String> COMMON_COLOR_NAMES = Set.of(
            "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
            "gold", "gray", "grey", "dark_gray", "dark_grey", "blue", "green", "aqua",
            "red", "light_purple", "pink", "yellow", "white", "reset", "bold",
            "italic", "underline", "strikethrough", "obfuscated");
    /** Proper nouns that legitimately stay identical across both languages. */
    private static final Set<String> PROPER_NOUNS = Set.of(
            "esp", "hud", "gui", "api", "url", "tps", "fps", "cps", "b/s", "km/h",
            "baritone", "discord", "telegram", "webhook", "imgur", "clientid",
            "sodium", "lithium", "viafabricplus", "meteor", "smtc", "mpris", "dbus",
            "ncp", "grim", "grimv3", "vivaldi", "2b2t", "constantiam", "folia",
            "deepseek", "evernight", "xaero", "linux", "macos", "windows",
            "alt", "shift", "ctrl", "mlg", "cev", "xqz", "bps", "paper", "xyz");
    /**
     * Chinese has no English plural suffix, so these keys intentionally use one {@code %s} less than
     * their English counterpart. Every other argument still has to line up.
     */
    private static final Set<String> PLURAL_SUFFIX_KEYS = Set.of(
            "evernight.ui.commands.Color.ListHeader",
            "evernight.ui.commands.TwoB2tApi.Day",
            "evernight.ui.commands.TwoB2tApi.Hour",
            "evernight.ui.commands.TwoB2tApi.Minute",
            "evernight.ui.commands.TwoB2tApi.Second");

    private static LangFile english;
    private static LangFile chinese;

    @BeforeAll
    static void loadLanguageTables() {
        Path languageDirectory = repositoryRoot().resolve(REPOSITORY_ROOT_MARKER);
        Path englishPath = languageDirectory.resolve("en_us.json");
        Path chinesePath = languageDirectory.resolve("zh_cn.json");
        assertTrue(Files.isRegularFile(englishPath), "缺少语言表: " + englishPath);
        assertTrue(Files.isRegularFile(chinesePath), "缺少语言表: " + chinesePath);
        english = load(englishPath);
        chinese = load(chinesePath);
    }

    @Test
    @DisplayName("语言表是合法 JSON：UTF-8、无 BOM、无重复键、值均为字符串")
    void tablesAreValidJson() {
        assertNoProblems(english, "en_us.json");
        assertNoProblems(chinese, "zh_cn.json");
        assertFalse(english.entries().isEmpty(), "en_us.json 没有任何键");
        assertFalse(chinese.entries().isEmpty(), "zh_cn.json 没有任何键");
    }

    @Test
    @DisplayName("所有键都属于 12 个 section 或原版 key./category. 前缀")
    void keysBelongToKnownSections() {
        List<String> issues = new ArrayList<>();
        collectUnknownSections(english, "en_us.json", issues);
        collectUnknownSections(chinese, "zh_cn.json", issues);
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("两份语言表的 section 集合与出现顺序一致")
    void sectionsAreConsistent() {
        List<String> englishSections = sectionsInOrder(english.entries());
        List<String> chineseSections = sectionsInOrder(chinese.entries());
        Set<String> missingInChinese = new TreeSet<>(englishSections);
        missingInChinese.removeAll(chineseSections);
        Set<String> missingInEnglish = new TreeSet<>(chineseSections);
        missingInEnglish.removeAll(englishSections);
        List<String> issues = new ArrayList<>();
        if (!missingInChinese.isEmpty()) {
            issues.add("zh_cn.json 缺少 section: " + String.join(", ", missingInChinese));
        }
        if (!missingInEnglish.isEmpty()) {
            issues.add("en_us.json 缺少 section: " + String.join(", ", missingInEnglish));
        }
        if (issues.isEmpty() && !englishSections.equals(chineseSections)) {
            issues.add("两份语言表的 section 顺序不一致（或同一 section 的键不连续）");
        }
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("两份语言表的键集完全相同")
    void keySetsMatch() {
        Set<String> missingInChinese = new TreeSet<>(english.entries().keySet());
        missingInChinese.removeAll(chinese.entries().keySet());
        Set<String> missingInEnglish = new TreeSet<>(chinese.entries().keySet());
        missingInEnglish.removeAll(english.entries().keySet());
        List<String> issues = new ArrayList<>();
        missingInChinese.forEach(key -> issues.add("zh_cn.json 缺少键: " + key));
        missingInEnglish.forEach(key -> issues.add("en_us.json 缺少键: " + key));
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("语言表没有空值")
    void valuesAreNotEmpty() {
        List<String> issues = new ArrayList<>();
        collectEmptyValues(english, "en_us.json", issues);
        collectEmptyValues(chinese, "zh_cn.json", issues);
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("尖括号只使用 <red>/<yellow>，其余会原样显示")
    void angleTagsAreSupported() {
        List<String> issues = new ArrayList<>();
        collectUnsupportedTags(english, "en_us.json", issues);
        collectUnsupportedTags(chinese, "zh_cn.json", issues);
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("值里没有反斜杠（换行请用 JSON 的 \\n 转义）")
    void valuesContainNoRawBackslash() {
        List<String> issues = new ArrayList<>();
        collectRawBackslashes(english, "en_us.json", issues);
        collectRawBackslashes(chinese, "zh_cn.json", issues);
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("中文没有直接照抄英文")
    void translationsAreNotVerbatimEnglish() {
        List<String> issues = new ArrayList<>();
        for (String key : sortedIntersection()) {
            String englishValue = english.entries().get(key);
            if (!englishValue.equals(chinese.entries().get(key))) {
                continue;
            }
            String sectionKey = key.startsWith("evernight.")
                    ? key.substring("evernight.".length())
                    : key;
            if (!sectionKey.startsWith("descriptions.") && !sectionKey.startsWith("ui.")) {
                continue;
            }
            if (PROPER_NOUNS.contains(englishValue.strip().toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (!WORD_PATTERN.matcher(englishValue).find()) {
                continue;
            }
            issues.add("zh_cn.json 直接照抄了英文: " + key + " = \"" + englishValue + "\"");
        }
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("占位符参数对齐：zh 不越界，个数差异仅限已登记的复数后缀")
    void placeholdersAreConsistent() {
        List<String> issues = new ArrayList<>();
        for (String key : sortedIntersection()) {
            int[] englishProfile = placeholderProfile(english.entries().get(key));
            int[] chineseProfile = placeholderProfile(chinese.entries().get(key));
            if (chineseProfile[0] > englishProfile[0]) {
                issues.add("zh_cn 引用了第 " + chineseProfile[0] + " 个参数，但 en_us 只有 "
                        + englishProfile[0] + " 个，String.format 会抛异常: " + key);
                continue;
            }
            if (chineseProfile[1] == englishProfile[1]) {
                continue;
            }
            boolean reviewedPluralSuffix = PLURAL_SUFFIX_KEYS.contains(key)
                    && chineseProfile[1] == englishProfile[1] - 1;
            if (!reviewedPluralSuffix) {
                issues.add("占位符个数不一致（en " + englishProfile[1] + " / zh "
                        + chineseProfile[1] + "）: " + key);
            }
        }
        assertTrue(issues.isEmpty(), String.join("\n", issues));
    }

    @Test
    @DisplayName("代码里静态引用的语言键都存在于两份语言表")
    void referencedKeysExistInBothTables() {
        Path sourceRoot = repositoryRoot().resolve("src/main/java");
        assertTrue(Files.isDirectory(sourceRoot), "缺少源码目录: " + sourceRoot);
        List<String> missing = new ArrayList<>();
        try (Stream<Path> sources = Files.walk(sourceRoot)) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                String text;
                try {
                    text = Files.readString(source, StandardCharsets.UTF_8);
                } catch (IOException failure) {
                    missing.add(source + " 读取失败（需要 UTF-8）：" + failure.getMessage());
                    continue;
                }
                collectMissingKeys(sourceRoot, source, text, missing);
            }
        } catch (IOException failure) {
            throw new AssertionError("遍历源码目录失败: " + sourceRoot, failure);
        }
        assertTrue(missing.isEmpty(),
                "以下键在代码中被引用但语言表缺失：\n" + String.join("\n", missing));
    }

    @Test
    @DisplayName("每个模块都有 names.modules 键")
    void moduleLabelsExistInBothTables() {
        List<String> missing = new ArrayList<>();
        forEachJavaSource((relative, text) -> {
            if (!MODULE_EXTENSION_PATTERN.matcher(text).find()
                    || text.contains("extends AddonModule")) {
                return;
            }
            Matcher names = SUPER_LITERAL_PATTERN.matcher(text);
            while (names.find()) {
                reportLabel(relative, text, names.start(), "evernight.names.modules.",
                        names.group(1), missing);
            }
        });
        assertTrue(missing.isEmpty(),
                "以下模块缺少显示名键（界面会显示完整键）：\n" + String.join("\n", missing));
    }

    @Test
    @DisplayName("每个设置标签都有 names.settings 键")
    void settingLabelsExistInBothTables() {
        List<String> missing = new ArrayList<>();
        forEachJavaSource((relative, text) -> {
            Map<String, String> assignedNames = collectStringAssignments(text);
            Matcher creations = SETTING_CREATION_PATTERN.matcher(text);
            while (creations.find()) {
                String name = creations.group(2) != null
                        ? creations.group(2) : assignedNames.get(creations.group(3));
                if (name == null || name.isBlank()) {
                    continue;
                }
                reportLabel(relative, text, creations.start(), "evernight.names.settings.",
                        name, missing);
            }
            Matcher registered = MODULE_SETTING_PATTERN.matcher(text);
            while (registered.find()) {
                reportLabel(relative, text, registered.start(), "evernight.names.settings.",
                        registered.group(1), missing);
            }
        });
        assertTrue(missing.isEmpty(),
                "以下设置缺少标签键（界面会显示完整键）：\n" + String.join("\n", missing));
    }

    @Test
    @DisplayName("每个 NamedEntry 枚举值都有 names.values 键")
    void enumValueLabelsExistInBothTables() {
        List<String> missing = new ArrayList<>();
        forEachJavaSource((relative, text) -> {
            for (String[] constant : enumConstants(text, true)) {
                String key = "evernight.names.values." + constant[2];
                if (!hasTranslationInBothTables(key)) {
                    missing.add(relative + " -> " + key
                            + "（" + constant[0] + "." + constant[1] + "）");
                }
            }
        });
        assertTrue(missing.isEmpty(),
                "以下枚举值缺少显示名键（界面会显示完整键）：\n" + String.join("\n", missing));
    }

    @Test
    @DisplayName("每个内置分类都有 names.categories 键")
    void categoryLabelsExistInBothTables() {
        List<String> missing = new ArrayList<>();
        forEachJavaSource((relative, text) -> {
            Matcher categories = CATEGORY_CREATION_PATTERN.matcher(text);
            while (categories.find()) {
                reportLabel(relative, text, categories.start(), "evernight.names.categories.",
                        categories.group(1), missing);
            }
        });
        assertTrue(missing.isEmpty(),
                "以下分类缺少标题键（界面会显示完整键）：\n" + String.join("\n", missing));
    }

    @Test
    @DisplayName("每个内置音效都有 names.sounds 键")
    void builtinSoundLabelsExistInBothTables() {
        List<String> missing = new ArrayList<>();
        forEachJavaSource((relative, text) -> {
            if (!relative.endsWith("BuiltinSound.java")) {
                return;
            }
            for (String[] constant : enumConstants(text, false)) {
                String key = "evernight.names.sounds." + constant[2];
                if (!hasTranslationInBothTables(key)) {
                    missing.add(relative + " -> " + key + "（" + constant[1] + "）");
                }
            }
        });
        assertTrue(missing.isEmpty(),
                "以下内置音效缺少显示名键（界面会显示完整键）：\n" + String.join("\n", missing));
    }

    private static void forEachJavaSource(BiConsumer<String, String> consumer) {
        Path sourceRoot = repositoryRoot().resolve("src/main/java");
        assertTrue(Files.isDirectory(sourceRoot), "缺少源码目录: " + sourceRoot);
        try (Stream<Path> sources = Files.walk(sourceRoot)) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                consumer.accept(sourceRoot.relativize(source).toString().replace('\\', '/'),
                        Files.readString(source, StandardCharsets.UTF_8));
            }
        } catch (IOException failure) {
            throw new AssertionError("遍历源码目录失败: " + sourceRoot, failure);
        }
    }

    private static boolean hasTranslationInBothTables(String key) {
        return english.entries().containsKey(key) && chinese.entries().containsKey(key);
    }

    private static void reportLabel(String relative, String text, int index, String prefix,
                                    String name, List<String> missing) {
        String key = prefix + name;
        if (!hasTranslationInBothTables(key)) {
            missing.add(relative + ":" + lineOf(text, index) + " -> " + key);
        }
    }

    private static Map<String, String> collectStringAssignments(String text) {
        Map<String, String> assignments = new LinkedHashMap<>();
        Matcher matcher = STRING_ASSIGNMENT_PATTERN.matcher(text);
        while (matcher.find()) {
            assignments.putIfAbsent(matcher.group(1), matcher.group(2));
        }
        return assignments;
    }

    /**
     * Parses the constant block of every enum in the file and resolves the text that
     * {@code NamedEntry#getDisplayName()} would look up: the default implementation uses
     * {@code getName()}, so the constant argument assigned to the field returned by {@code getName()}
     * is the label key.
     *
     * @param namedEntryOnly skip enums that do not implement {@code NamedEntry}, those that override
     *                       {@code getDisplayName()} (their text does not come from the table) and
     *                       {@link #UNRENDERED_ENUMS}
     * @return {@code {enumName, constantName, displayName}} for constants whose name is resolvable
     */
    private static List<String[]> enumConstants(String text, boolean namedEntryOnly) {
        List<String[]> constants = new ArrayList<>();
        String stripped = stripComments(text);
        Matcher declaration = ENUM_DECLARATION_PATTERN.matcher(stripped);
        while (declaration.find()) {
            String enumName = declaration.group(1);
            if (namedEntryOnly && (!declaration.group(2).contains("NamedEntry")
                    || UNRENDERED_ENUMS.contains(enumName))) {
                continue;
            }
            int bodyStart = declaration.end() - 1;
            int bodyEnd = matching(stripped, bodyStart, '{', '}');
            if (bodyEnd <= bodyStart) {
                continue;
            }
            String body = stripped.substring(bodyStart + 1, bodyEnd);
            if (namedEntryOnly && body.contains("getDisplayName")) {
                continue;
            }
            EnumNameSource nameSource = namedEntryOnly ? enumNameSource(enumName, body) : null;
            if (namedEntryOnly && nameSource == null) {
                continue;
            }
            String constantsBlock = splitTopLevel(body, ';').get(0);
            for (String segment : splitTopLevel(constantsBlock, ',')) {
                Matcher constant = ENUM_CONSTANT_PATTERN.matcher(segment);
                if (!constant.find()) {
                    continue;
                }
                String displayName = constantDisplayName(segment, constant.end(), nameSource);
                if (displayName == null) {
                    continue;
                }
                constants.add(new String[] {enumName, constant.group(1), displayName});
            }
        }
        return constants;
    }

    /**
     * Describes where an enum's {@code getName()} text comes from.
     *
     * @param literal        a text returned directly by {@code getName()}, or {@code null}
     * @param parameterIndex constructor parameter copied into the returned field, or {@code -1}
     */
    private record EnumNameSource(String literal, int parameterIndex) {
    }

    /**
     * @return how {@code getName()} resolves the label, or {@code null} when it cannot be determined
     *         statically (arithmetic, calls, inherited fields, ...)
     */
    private static EnumNameSource enumNameSource(String enumName, String body) {
        Matcher method = Pattern.compile(
                "public\\s+String\\s+getName\\s*\\(\\s*\\)\\s*\\{([^{}]*)\\}").matcher(body);
        if (!method.find()) {
            return null;
        }
        String methodBody = method.group(1);
        Matcher literal = Pattern.compile("return\\s+\"([^\"]*)\"").matcher(methodBody);
        if (literal.find()) {
            return new EnumNameSource(literal.group(1), -1);
        }
        Matcher field = Pattern.compile("return\\s+(?:this\\.)?(\\w+)\\s*;").matcher(methodBody);
        if (!field.find()) {
            return null;
        }
        Matcher assignment = Pattern.compile("this\\." + Pattern.quote(field.group(1))
                + "\\s*=\\s*(\\w+)\\s*;").matcher(body);
        if (!assignment.find()) {
            return null;
        }
        String parameter = assignment.group(1);
        Matcher constructor = Pattern.compile("\\b" + Pattern.quote(enumName)
                + "\\s*\\(([^)]*)\\)\\s*\\{").matcher(body);
        if (!constructor.find()) {
            return null;
        }
        String[] parameters = constructor.group(1).split(",");
        for (int index = 0; index < parameters.length; index++) {
            String parameterName = parameters[index].trim();
            int lastSpace = parameterName.lastIndexOf(' ');
            if (lastSpace >= 0) {
                parameterName = parameterName.substring(lastSpace + 1);
            }
            if (parameterName.equals(parameter)) {
                return new EnumNameSource(null, index);
            }
        }
        return null;
    }

    /**
     * @return the label of one enum constant, or {@code null} when it is not a plain literal
     *         (for enums without a resolvable {@code getName()} the last string argument is used)
     */
    private static String constantDisplayName(String segment, int searchFrom,
                                              EnumNameSource nameSource) {
        int open = segment.indexOf('(', searchFrom);
        if (open < 0) {
            return null;
        }
        int close = matching(segment, open, '(', ')');
        if (close <= open) {
            return null;
        }
        List<String> arguments = splitTopLevel(segment.substring(open + 1, close), ',');
        if (nameSource != null && nameSource.literal() != null) {
            return nameSource.literal();
        }
        int index = nameSource == null ? arguments.size() - 1 : nameSource.parameterIndex();
        if (index < 0 || index >= arguments.size()) {
            return null;
        }
        Matcher literal = Pattern.compile("^\\s*\"([^\"]*)\"\\s*$").matcher(arguments.get(index));
        return literal.find() ? literal.group(1) : null;
    }

    /** Removes line and block comments while leaving string contents intact. */
    private static String stripComments(String text) {
        StringBuilder result = new StringBuilder(text.length());
        boolean inString = false;
        boolean inChar = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            char next = index + 1 < text.length() ? text.charAt(index + 1) : '\0';
            if (inLineComment) {
                if (character == '\n') {
                    inLineComment = false;
                    result.append(character);
                }
                continue;
            }
            if (inBlockComment) {
                if (character == '*' && next == '/') {
                    inBlockComment = false;
                    index++;
                }
                continue;
            }
            if (inString) {
                result.append(character);
                if (character == '\\' && next != '\0') {
                    result.append(next);
                    index++;
                } else if (character == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                result.append(character);
                if (character == '\\' && next != '\0') {
                    result.append(next);
                    index++;
                } else if (character == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (character == '"') {
                inString = true;
                result.append(character);
            } else if (character == '\'') {
                inChar = true;
                result.append(character);
            } else if (character == '/' && next == '/') {
                inLineComment = true;
                index++;
            } else if (character == '/' && next == '*') {
                inBlockComment = true;
                index++;
            } else {
                result.append(character);
            }
        }
        return result.toString();
    }

    /** @return index of the {@code close} bracket matching {@code openIndex}, or the text length */
    private static int matching(String text, int openIndex, char open, char close) {
        int depth = 0;
        boolean inString = false;
        boolean inChar = false;
        for (int index = openIndex; index < text.length(); index++) {
            char character = text.charAt(index);
            if (inString) {
                if (character == '\\') {
                    index++;
                } else if (character == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (character == '\\') {
                    index++;
                } else if (character == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (character == '"') {
                inString = true;
            } else if (character == '\'') {
                inChar = true;
            } else if (character == open) {
                depth++;
            } else if (character == close) {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        return text.length();
    }

    /** Splits on {@code separator} while ignoring brackets and string/char literals. */
    private static List<String> splitTopLevel(String text, char separator) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        boolean inString = false;
        boolean inChar = false;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (inString) {
                if (character == '\\') {
                    index++;
                } else if (character == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (character == '\\') {
                    index++;
                } else if (character == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (character == '"') {
                inString = true;
            } else if (character == '\'') {
                inChar = true;
            } else if (character == '(' || character == '[' || character == '{') {
                depth++;
            } else if (character == ')' || character == ']' || character == '}') {
                depth--;
            } else if (depth == 0 && character == separator) {
                parts.add(text.substring(start, index));
                start = index + 1;
            }
        }
        parts.add(text.substring(start));
        return parts;
    }

    private static void collectMissingKeys(Path sourceRoot, Path source, String text,
                                           List<String> missing) {
        String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
        Matcher translationCalls = TRANSLATION_CALL_PATTERN.matcher(text);
        while (translationCalls.find()) {
            String key = resolveKey(translationCalls.group(1), translationCalls.group(2), text,
                    translationCalls.end());
            if (key != null) {
                reportIfMissing(relative, lineOf(text, translationCalls.start()), key, missing);
            }
        }
        Matcher clientChineseCalls = CLIENT_CHINESE_PATTERN.matcher(text);
        while (clientChineseCalls.find()) {
            String following = text.substring(clientChineseCalls.end()).stripLeading();
            if (following.startsWith("+")) {
                continue;
            }
            reportIfMissing(relative, lineOf(text, clientChineseCalls.start()),
                    clientChineseCalls.group(1), missing);
        }
    }

    /**
     * @return the full key referenced by a literal translation call, or {@code null} when the call
     *         builds its key at runtime or targets a foreign (addon) namespace
     */
    private static String resolveKey(String method, String literal, String text, int callEnd) {
        String following = text.substring(callEnd).stripLeading();
        if (following.startsWith("+")) {
            return null;
        }
        if (literal.isEmpty() || literal.endsWith(".")) {
            return null;
        }
        if ("get".equals(method) || "find".equals(method)) {
            return literal.startsWith("evernight.") ? literal : null;
        }
        String prefix = KEY_PREFIXES.get(method);
        return prefix == null ? null : prefix + literal;
    }

    private static void reportIfMissing(String relative, int line, String key,
                                        List<String> missing) {
        if (!english.entries().containsKey(key) || !chinese.entries().containsKey(key)) {
            missing.add(relative + ":" + line + " -> " + key);
        }
    }

    private static int lineOf(String text, int index) {
        int line = 1;
        for (int position = 0; position < index; position++) {
            if (text.charAt(position) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static void assertNoProblems(LangFile file, String name) {
        assertTrue(file.problems().isEmpty(),
                name + ":\n" + String.join("\n", file.problems()));
    }

    private static void collectUnknownSections(LangFile file, String name, List<String> issues) {
        for (String key : file.entries().keySet()) {
            if (isVanillaKey(key)) {
                continue;
            }
            if (sectionOf(key) == null) {
                issues.add(name + " 的键不属于 12 个 section（不会被读取）: " + key);
            }
        }
    }

    private static void collectEmptyValues(LangFile file, String name, List<String> issues) {
        for (Map.Entry<String, String> entry : file.entries().entrySet()) {
            if (entry.getValue().isBlank()) {
                issues.add(name + " 空值: " + entry.getKey());
            }
        }
    }

    private static void collectUnsupportedTags(LangFile file, String name, List<String> issues) {
        for (Map.Entry<String, String> entry : file.entries().entrySet()) {
            Matcher matcher = ANGLE_TAG_PATTERN.matcher(entry.getValue());
            while (matcher.find()) {
                String tag = matcher.group(1).toLowerCase(Locale.ROOT);
                if (COMMON_COLOR_NAMES.contains(tag) && !SUPPORTED_TAGS.contains(tag)) {
                    issues.add(name + " 写了 <" + matcher.group(1)
                            + ">，但只会认 <red>/<yellow>，它会原样显示: " + entry.getKey());
                }
            }
        }
    }

    private static void collectRawBackslashes(LangFile file, String name, List<String> issues) {
        for (Map.Entry<String, String> entry : file.entries().entrySet()) {
            if (entry.getValue().indexOf('\\') >= 0) {
                issues.add(name + " 值里有反斜杠，JSON 解析后会原样显示（换行请写 \\n 转义）: "
                        + entry.getKey());
            }
        }
    }

    private static List<String> sortedIntersection() {
        Set<String> keys = new TreeSet<>(english.entries().keySet());
        keys.retainAll(chinese.entries().keySet());
        return new ArrayList<>(keys);
    }

    private static String sectionOf(String key) {
        if (isVanillaKey(key)) {
            return null;
        }
        String bestMatch = null;
        for (String section : SECTIONS) {
            if (key.startsWith(section + ".")
                    && (bestMatch == null || section.length() > bestMatch.length())) {
                bestMatch = section;
            }
        }
        return bestMatch;
    }

    private static boolean isVanillaKey(String key) {
        for (String prefix : VANILLA_PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> sectionsInOrder(Map<String, String> entries) {
        List<String> order = new ArrayList<>();
        for (String key : entries.keySet()) {
            String section = sectionOf(key);
            if (section == null) {
                continue;
            }
            if (order.isEmpty() || !order.getLast().equals(section)) {
                order.add(section);
            }
        }
        return order;
    }

    /**
     * @return {@code {highest referenced argument, total placeholder count}}; explicit indexes like
     *         {@code %1$d ... %3$s} yield {@code {3, 2}}
     */
    private static int[] placeholderProfile(String value) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(value);
        int total = 0;
        int highestExplicitIndex = 0;
        while (matcher.find()) {
            if ("%".equals(matcher.group(2))) {
                continue;
            }
            total++;
            if (matcher.group(1) != null) {
                highestExplicitIndex = Math.max(highestExplicitIndex,
                        Integer.parseInt(matcher.group(1)));
            }
        }
        if (highestExplicitIndex > 0) {
            return new int[] {highestExplicitIndex, total};
        }
        return new int[] {total, total};
    }

    private static LangFile load(Path path) {
        List<String> problems = new ArrayList<>();
        Map<String, String> entries = new LinkedHashMap<>();
        String text;
        try {
            text = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            problems.add("读取失败（文件必须是 UTF-8）: " + failure);
            return new LangFile(entries, problems);
        }
        if (text.startsWith("\uFEFF")) {
            problems.add("带 UTF-8 BOM，Gson 会把 BOM 当成 JSON 内容而解析失败");
        }
        JsonReader reader = new JsonReader(new StringReader(text));
        reader.setStrictness(Strictness.STRICT);
        try {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                problems.add("顶层必须是 JSON 对象");
                return new LangFile(entries, problems);
            }
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (entries.containsKey(key)) {
                    problems.add("重复键（Gson 保留后者）: " + key);
                }
                if (reader.peek() == JsonToken.STRING) {
                    entries.put(key, reader.nextString());
                } else {
                    problems.add("值必须是字符串: " + key);
                    reader.skipValue();
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                problems.add("JSON 结束后还有多余内容");
            }
        } catch (IOException | RuntimeException failure) {
            problems.add("不是合法 JSON: " + failure.getMessage());
        }
        return new LangFile(entries, problems);
    }

    /**
     * Walks up from the working directory so the test also works from an IDE that starts in a
     * subdirectory. Gradle runs tests with the project directory as working directory.
     */
    private static Path repositoryRoot() {
        Path current = Path.of("").toAbsolutePath();
        for (Path candidate = current; candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve(REPOSITORY_ROOT_MARKER))) {
                return candidate;
            }
        }
        throw new IllegalStateException("找不到仓库根目录（需要包含 " + REPOSITORY_ROOT_MARKER
                + "），当前目录: " + current);
    }

    private record LangFile(Map<String, String> entries, List<String> problems) {
    }
}
