package openphotex.pod;

import static openphotex.internal.Bytes.putI32;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * POD1 writing. Ports {@code src/pod/write.ts}: the engine reads directory records straight into its own struct, so a
 * name that does not fit its 32 bytes is refused, never truncated.
 */
public final class Pod1Writer {
    private Pod1Writer() {}

    private static final int HEADER_SIZE = 84;
    private static final int COMMENT_SIZE = 80;
    private static final int NAME_SIZE = 32;
    private static final int ENTRY_SIZE = 40;
    private static final int MAX_ENTRIES = 8192;
    /** The engine reads sizes and offsets as signed 32-bit. */
    private static final int MAX_ARCHIVE_SIZE = 0x7FFFFFFF;

    /**
     * @param name the path exactly as it is to be stored; by convention upper case with {@code \} separators
     * @param length payload size in bytes
     * @param paletteName the palette record of a {@code .RAW}, only to preserve one read from an archive; usually null
     */
    public record DirectoryEntry(String name, long length, String paletteName) {}

    /** A file to store; {@code paletteName} as in {@link DirectoryEntry}. */
    public record FileEntry(String name, byte[] data, String paletteName) {
        public FileEntry(String name, byte[] data) {
            this(name, data, null);
        }
    }

    /**
     * Encode a header and directory. The payloads, concatenated in the same order, follow it directly.
     *
     * @throws PodWriteException when the entries cannot be stored as a valid POD1
     */
    public static byte[] buildPod1Directory(String comment, List<DirectoryEntry> entries) {
        if (entries.isEmpty() || entries.size() > MAX_ENTRIES) {
            throw new PodWriteException("BAD_ENTRY_COUNT", "A POD1 holds 1 to " + MAX_ENTRIES + " entries, not " + entries.size() + ".", null);
        }
        byte[] commentBytes = encodeText(comment, "The comment", null);
        if (commentBytes.length > COMMENT_SIZE - 1) {
            throw new PodWriteException("BAD_TEXT",
                    "The comment is " + commentBytes.length + " bytes; the field holds " + (COMMENT_SIZE - 1) + ".", null);
        }
        int directoryEnd = HEADER_SIZE + entries.size() * ENTRY_SIZE;
        byte[] out = new byte[directoryEnd];
        putI32(out, 0, entries.size());
        System.arraycopy(commentBytes, 0, out, 4, commentBytes.length);

        Map<String, Integer> seen = new HashMap<>();
        long payloadOffset = directoryEnd;
        for (int i = 0; i < entries.size(); i++) {
            DirectoryEntry entry = entries.get(i);
            byte[] field = encodeNameField(entry, i);
            Integer first = seen.putIfAbsent(Js.upper(entry.name().replace('\\', '/')), i);
            if (first != null) {
                throw new PodWriteException("DUPLICATE_NAME", "Entry " + i + " (" + entry.name() + ") repeats the path of entry " + first + ".", i);
            }
            if (entry.length() < 0) {
                throw OpenPhotexException.range("Entry " + i + " (" + entry.name() + ") has an invalid length: " + entry.length());
            }
            if (entry.length() > MAX_ARCHIVE_SIZE - payloadOffset) {
                throw new PodWriteException("TOO_LARGE",
                        "The archive would exceed " + MAX_ARCHIVE_SIZE + " bytes at entry " + i + " (" + entry.name() + ").", i);
            }
            int record = HEADER_SIZE + i * ENTRY_SIZE;
            System.arraycopy(field, 0, out, record, NAME_SIZE);
            putI32(out, record + NAME_SIZE, (int) entry.length());
            putI32(out, record + NAME_SIZE + 4, (int) payloadOffset);
            payloadOffset += entry.length();
        }
        return out;
    }

    /** A complete POD1: the directory followed by every payload, in order. */
    public static byte[] writePod1(String comment, List<FileEntry> entries) {
        byte[] directory = buildPod1Directory(comment,
                entries.stream().map(e -> new DirectoryEntry(e.name(), e.data().length, e.paletteName())).toList());
        int size = directory.length + entries.stream().mapToInt(e -> e.data().length).sum();
        ByteArrayOutputStream out = new ByteArrayOutputStream(size);
        out.writeBytes(directory);
        for (FileEntry entry : entries) out.writeBytes(entry.data());
        return out.toByteArray();
    }

    /** The entries of a parsed archive, in the form {@link #buildPod1Directory} takes. */
    public static List<DirectoryEntry> pod1DirectoryEntries(List<PodEntry> entries) {
        return entries.stream().map(e -> new DirectoryEntry(e.name(), e.length(), e.paletteName())).toList();
    }

    /** path NUL [palette NUL] zeros: 32 bytes. */
    private static byte[] encodeNameField(DirectoryEntry entry, int index) {
        String name = entry.name();
        String palette = entry.paletteName();
        if (isUnusableName(name)) {
            throw new PodWriteException("BAD_NAME", "Entry " + index + " has an unusable name: " + quote(name), index);
        }
        byte[] path = encodeText(name, "Entry " + index + " name", index);
        if (path.length + 1 > NAME_SIZE) {
            throw new PodWriteException("NAME_TOO_LONG",
                    "Entry " + index + " (" + name + ") is " + path.length + " bytes; a POD1 name holds " + (NAME_SIZE - 1) + ".", index);
        }
        byte[] field = new byte[NAME_SIZE];
        System.arraycopy(path, 0, field, 0, path.length);
        if (palette != null && !palette.isEmpty()) {
            boolean bare = !hasControl(palette) && palette.chars().noneMatch(c -> c == '\\' || c == '/' || c == ':');
            if (!Js.upper(name).endsWith(".RAW") || !Js.upper(palette).endsWith(".ACT") || !bare) {
                throw new PodWriteException("BAD_PALETTE",
                        "Entry " + index + " (" + name + "): a palette record is a bare .ACT name on a .RAW entry, not " + quote(palette) + ".", index);
            }
            byte[] record = encodeText(palette, "Entry " + index + " palette", index);
            if (path.length + 1 + record.length + 1 > NAME_SIZE) {
                throw new PodWriteException("NAME_TOO_LONG",
                        "Entry " + index + " (" + name + ") and its palette " + palette + " do not fit the " + NAME_SIZE + "-byte name field.", index);
            }
            System.arraycopy(record, 0, field, path.length + 1, record.length);
        }
        return field;
    }

    /** A name no archive can store: empty, with a control character or a colon, or padded with whitespace. */
    static boolean isUnusableName(String name) {
        return name == null || name.isEmpty() || hasControl(name) || name.indexOf(':') >= 0 || !name.equals(Js.trim(name));
    }

    private static boolean hasControl(String text) {
        return text.chars().anyMatch(c -> c < 0x20);
    }

    /** windows-1252 bytes of {@code text}, or {@code BAD_TEXT}. Shared with the POD2 writer. */
    static byte[] encodeText(String text, String what, Integer index) {
        int bad = Windows1252.firstUnencodable(text);
        if (bad >= 0) {
            throw new PodWriteException("BAD_TEXT",
                    what + " contains " + quote(text.substring(bad, bad + 1)) + ", which the archive's 8-bit text cannot store.", index);
        }
        return Windows1252.encode(text);
    }

    /** {@code JSON.stringify(text)}, for error messages. */
    static String quote(String text) {
        if (text == null) return "null";
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean pair = Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1));
            switch (c) {
                case '"', '\\' -> out.append('\\').append(c);
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> {
                    if (pair) out.append(c).append(text.charAt(++i));
                    else if (c < 0x20 || Character.isSurrogate(c)) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }
}
