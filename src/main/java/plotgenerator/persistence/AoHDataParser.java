package plotgenerator.persistence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Age of History 系列数据文件的<b>宽容 JSON 解析器</b>。
 *
 * <p>经销商导出的 AoH 数据文件（ProvincePoints.json、cities.json、Config.json
 * 等）并不是合法 JSON：键名不带引号（{@code pX:[...]}），值也可以是裸标识符
 * （{@code Age_of_History: Data,}）。标准解析器（gson、Jackson）无法直接处理，
 * 因此这里实现一个递归下降的小型解析器，把这样的文本解析为标准的
 * {@code Map / List / String / Double} 结构。</p>
 *
 * <h3>支持的语法</h3>
 * <ul>
 *   <li>对象：{@code { 键: 值, 键: 值, ... }}，键可以是带引号的字符串或裸标识符；</li>
 *   <li>数组：{@code [ 值, 值, ... ]}；</li>
 *   <li>字符串：{@code "..." }（支持 {@code \" \\ \/ \n \t \r} 等转义）；</li>
 *   <li>裸标识符：字母/下划线开头，解析为字符串（例如 {@code Data}、
 *       {@code Age_of_History}）；</li>
 *   <li>数字：整数或小数，可能带负号，解析为 {@code Double}；</li>
 *   <li>容许尾随逗号、键值对与数组元素之间的任意空白。</li>
 * </ul>
 *
 * <p>本类只读不改、无状态，供 {@link AoHMapImporter} 使用。</p>
 *
 * @since 1.5.5
 */
public final class AoHDataParser {

    private AoHDataParser() {
    }

    /**
     * 把一段 AoH 数据文本解析为 {@code Map<String,Object>}、
     * {@code List<Object>}、{@code String} 或 {@code Double}。
     *
     * @throws java.io.IOException 文本结构非法时抛出
     */
    public static Object parse(String text) throws java.io.IOException {
        if (text == null) {
            throw new java.io.IOException("待解析的文本为空");
        }
        Reader reader = new Reader(text);
        reader.skipWhitespace();
        Object value = reader.readValue();
        reader.skipWhitespace();
        if (reader.hasNext()) {
            throw new java.io.IOException(
                "AoH 数据解析：正文结束后仍有多余字符（位置 "
                    + reader.position() + "）");
        }
        return value;
    }

    /** 取一个对象类型的节点；非对象返回空表。 */
    public static Map<String, Object> asObject(Object node) {
        if (node instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) node;
            return map;
        }
        return Collections.emptyMap();
    }

    /** 取一个数组类型的节点；非数组返回空表。 */
    public static List<Object> asArray(Object node) {
        if (node instanceof List) {
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) node;
            return list;
        }
        return Collections.emptyList();
    }

    /** 取字符串值；不存在或非字符串返回 {@code null}。 */
    public static String asString(Object node) {
        return node instanceof String ? (String) node : null;
    }

    /** 取数字值；不存在或非数字返回 {@code null}。 */
    public static Double asNumber(Object node) {
        return node instanceof Double ? (Double) node : null;
    }

    /** 取数字并四舍五入为 int；不存在返回 {@code fallback}。 */
    public static int asInt(Object node, int fallback) {
        Double value = asNumber(node);
        return value == null ? fallback : (int) Math.round(value);
    }

    // ------------------------------------------------------------------
    // 解析器实现
    // ------------------------------------------------------------------

    /**
     * 小型词法 + 语法分析器。{@code readValue} 递归下降，遇到
     * {@code { } [ ] : ,} 与字面量分别处理。
     */
    private static final class Reader {

        private final char[] chars;
        private int index;

        private Reader(String text) {
            this.chars = text.toCharArray();
            this.index = 0;
        }

        private int position() {
            return index;
        }

        private boolean hasNext() {
            return index < chars.length;
        }

        private char peek() {
            return chars[index];
        }

        private void skipWhitespace() {
            while (index < chars.length) {
                char c = chars[index];
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r'
                        || c == '\u00A0' || c == '\uFEFF') {
                    index++;
                } else {
                    break;
                }
            }
        }

        private Object readValue() throws java.io.IOException {
            skipWhitespace();
            if (!hasNext()) {
                throw new java.io.IOException("AoH 数据解析：在位置 "
                    + index + " 处期待一个值，但文本已结束");
            }
            char c = peek();
            switch (c) {
                case '{':
                    return readObject();
                case '[':
                    return readArray();
                case '"':
                case '\'':
                    return readString();
                default:
                    if (isNumberStart(c)) {
                        return readNumber();
                    }
                    if (isIdentifierStart(c)) {
                        // 裸标识符（如 Data、true）按字符串处理
                        return readIdentifier();
                    }
                    throw new java.io.IOException("AoH 数据解析：在位置 "
                        + index + " 处遇到非法字符 '" + c + "'");
            }
        }

        private Map<String, Object> readObject() throws java.io.IOException {
            Map<String, Object> object = new LinkedHashMap<>();
            index++; // 跳过 '{'
            skipWhitespace();
            if (hasNext() && peek() == '}') {
                index++;
                return object;
            }
            while (true) {
                skipWhitespace();
                if (!hasNext()) {
                    throw new java.io.IOException(
                        "AoH 数据解析：对象未闭合（缺少 '}'）");
                }
                if (peek() == '}') {
                    break;
                }
                String key = readKey();
                skipWhitespace();
                if (!hasNext() || peek() != ':') {
                    throw new java.io.IOException(
                        "AoH 数据解析：键 '" + key + "' 之后期待 ':'（位置 "
                            + index + "）");
                }
                index++; // 跳过 ':'
                Object value = readValue();
                object.put(key, value);
                skipWhitespace();
                if (!hasNext()) {
                    throw new java.io.IOException(
                        "AoH 数据解析：对象未闭合（缺少 '}'）");
                }
                char next = peek();
                if (next == ',') {
                    index++;
                    continue;
                }
                if (next == '}') {
                    break;
                }
                throw new java.io.IOException("AoH 数据解析：键值对之后期待 ',' 或 '}'（位置 "
                    + index + "）");
            }
            index++; // 跳过 '}'
            return object;
        }

        private String readKey() throws java.io.IOException {
            if (!hasNext()) {
                throw new java.io.IOException("AoH 数据解析：期待键名，但文本已结束");
            }
            char c = peek();
            if (c == '"' || c == '\'') {
                return readString();
            }
            if (isIdentifierStart(c)) {
                return readIdentifier();
            }
            throw new java.io.IOException("AoH 数据解析：在位置 "
                + index + " 处期待键名，遇到 '" + c + "'");
        }

        private List<Object> readArray() throws java.io.IOException {
            List<Object> array = new ArrayList<>();
            index++; // 跳过 '['
            skipWhitespace();
            if (hasNext() && peek() == ']') {
                index++;
                return array;
            }
            while (true) {
                Object value = readValue();
                array.add(value);
                skipWhitespace();
                if (!hasNext()) {
                    throw new java.io.IOException(
                        "AoH 数据解析：数组未闭合（缺少 ']'）");
                }
                char next = peek();
                if (next == ',') {
                    index++;
                    skipWhitespace();
                    // 容忍尾随逗号
                    if (hasNext() && peek() == ']') {
                        break;
                    }
                    continue;
                }
                if (next == ']') {
                    break;
                }
                throw new java.io.IOException("AoH 数据解析：数组元素之后期待 ',' 或 ']'（位置 "
                    + index + "）");
            }
            index++; // 跳过 ']'
            return array;
        }

        private String readString() throws java.io.IOException {
            char quote = chars[index];
            index++; // 跳过引号
            StringBuilder builder = new StringBuilder();
            while (index < chars.length) {
                char c = chars[index++];
                if (c == quote) {
                    return builder.toString();
                }
                if (c == '\\') {
                    if (index >= chars.length) {
                        throw new java.io.IOException(
                            "AoH 数据解析：字符串转义序列不完整");
                    }
                    char escaped = chars[index++];
                    switch (escaped) {
                        case '"':
                            builder.append('"');
                            break;
                        case '\'':
                            builder.append('\'');
                            break;
                        case '\\':
                            builder.append('\\');
                            break;
                        case '/':
                            builder.append('/');
                            break;
                        case 'n':
                            builder.append('\n');
                            break;
                        case 't':
                            builder.append('\t');
                            break;
                        case 'r':
                            builder.append('\r');
                            break;
                        case 'b':
                            builder.append('\b');
                            break;
                        case 'f':
                            builder.append('\f');
                            break;
                        case 'u':
                            builder.append(readUnicodeEscape());
                            break;
                        default:
                            // 未知转义：原样保留字符
                            builder.append(escaped);
                            break;
                    }
                } else {
                    builder.append(c);
                }
            }
            throw new java.io.IOException("AoH 数据解析：字符串未闭合");
        }

        private char readUnicodeEscape() throws java.io.IOException {
            if (index + 4 > chars.length) {
                throw new java.io.IOException(
                    "AoH 数据解析：\\u 转义序列不完整");
            }
            String hex = new String(chars, index, 4);
            index += 4;
            try {
                return (char) Integer.parseInt(hex, 16);
            } catch (NumberFormatException ex) {
                throw new java.io.IOException(
                    "AoH 数据解析：非法的 \\u 转义序列: " + hex);
            }
        }

        private String readIdentifier() {
            int start = index;
            while (index < chars.length && isIdentifierPart(chars[index])) {
                index++;
            }
            return new String(chars, start, index - start);
        }

        private Double readNumber() throws java.io.IOException {
            int start = index;
            if (peek() == '-') {
                index++;
            }
            while (index < chars.length) {
                char c = chars[index];
                if ((c >= '0' && c <= '9') || c == '.' || c == 'e'
                        || c == 'E' || c == '+' || c == '-') {
                    index++;
                } else {
                    break;
                }
            }
            String token = new String(chars, start, index - start);
            try {
                return Double.parseDouble(token);
            } catch (NumberFormatException ex) {
                throw new java.io.IOException(
                    "AoH 数据解析：非法的数字字面量: " + token);
            }
        }

        private static boolean isIdentifierStart(char c) {
            return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                || c == '_' || c == '$' || c > 0x7F;
        }

        private static boolean isIdentifierPart(char c) {
            return isIdentifierStart(c) || (c >= '0' && c <= '9');
        }

        private static boolean isNumberStart(char c) {
            return (c >= '0' && c <= '9') || c == '-';
        }
    }
}
