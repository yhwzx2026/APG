package plotgenerator.importer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * Reads Paradox text data while honoring the common Unicode BOM variants.
 */
public final class BomAwareTextReader {

    private BomAwareTextReader() {
    }

    static String read(File file) throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException("文本文件不存在: " + (file == null ? "null" : file.getPath()));
        }

        byte[] bytes = Files.readAllBytes(file.toPath());
        Charset charset = StandardCharsets.UTF_8;
        int offset = 0;

        if (startsWith(bytes, 0xEF, 0xBB, 0xBF)) {
            offset = 3;
        } else if (startsWith(bytes, 0xFF, 0xFE)) {
            charset = StandardCharsets.UTF_16LE;
            offset = 2;
        } else if (startsWith(bytes, 0xFE, 0xFF)) {
            charset = StandardCharsets.UTF_16BE;
            offset = 2;
        }

        try {
            CharBuffer decoded = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset));
            String text = decoded.toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException ex) {
            throw new IOException(
                "无法按 " + charset.displayName()
                    + " 解码文件，请保存为UTF-8或带BOM的UTF-16: "
                    + file.getPath(),
                ex);
        }
    }

    public static List<String> readLines(File file) throws IOException {
        return Arrays.asList(read(file).split("\\R", -1));
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xFF) != prefix[i]) return false;
        }
        return true;
    }
}
