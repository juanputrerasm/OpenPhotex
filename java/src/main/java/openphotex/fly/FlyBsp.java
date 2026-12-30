package openphotex.fly;

import static openphotex.internal.Bytes.putI32;
import static openphotex.internal.Bytes.u32;

import java.io.ByteArrayOutputStream;
import java.util.Set;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.model.BinModel;
import openphotex.model.BinParser;
import openphotex.model.Mrgl;

/**
 * Fly!'s {@code .BSP} models, the big structures a scenery set places: an MRGL model cut up for a painter's-algorithm
 * renderer. Ports {@code src/fly/bsp.ts}, which gives the layout; see also {@code docs/FLY.md}.
 *
 * @param model every node's faces over the shared vertex list, as {@link BinParser#parseBin} returns a .BIN
 * @param nodeCount how many BSP nodes (splitting planes) the file has
 */
public record FlyBsp(BinModel model, int nodeCount) {
    private static final Set<String> STRUCTURE = Set.of("bgno", "endo", "root", "frnt", "back");
    private static final int TAG_SIZE = 7;

    /** The name of the tag at {@code at} ({@code <name>} and a NUL), or null when there is none. */
    private static String tag(byte[] b, int at) {
        if (at > b.length - TAG_SIZE || b[at] != '<' || b[at + 5] != '>' || b[at + 6] != 0) return null;
        for (int i = at + 1; i < at + 5; i++) {
            if (b[i] != ' ' && (b[i] < 'a' || b[i] > 'z')) return null;
        }
        return Windows1252.decode(b, at + 1, at + 5);
    }

    /** @param sourceName for the error messages */
    public static FlyBsp parseFlyBsp(byte[] bytes, String sourceName) {
        int vertices = -1;
        int vertexBytes = 0;
        ByteArrayOutputStream records = new ByteArrayOutputStream();
        int nodeCount = 0;
        int at = 0;
        while (at < bytes.length) {
            String tag = tag(bytes, at);
            if (tag == null) throw error(sourceName, "expected a tag at 0x" + Integer.toHexString(at));
            int start = at;
            at += TAG_SIZE;
            if (tag.equals("vbin") || tag.equals("ibin")) {
                if (at + 4 > bytes.length) throw error(sourceName, "<" + tag + "> has no length");
                long length = u32(bytes, at);
                if (at + 4 + length > bytes.length) throw error(sourceName, "<" + tag + "> runs past the end");
                if (tag.equals("vbin")) {
                    if (length % 12 != 0) throw error(sourceName, "<vbin> is " + length + " bytes, not whole vertices");
                    vertices = at + 4;
                    vertexBytes = (int) length;
                }
                at += 4 + (int) length;
            } else if (tag.equals("abcd")) {
                nodeCount++;
                at += 16;
            } else if (tag.equals("mrgl")) {
                // The records run to the next structural tag; MRGL has no length of its own to go by.
                int end = at;
                while (end < bytes.length && !isStructure(tag(bytes, end))) end++;
                if (end - at < 4 || u32(bytes, end - 4) != 0) {
                    throw error(sourceName, "the <mrgl> at 0x" + Integer.toHexString(start) + " does not end in MRGL_EOL");
                }
                records.write(bytes, at, end - 4 - at);
                at = end;
            } else if (!isStructure(tag)) {
                throw error(sourceName, "unknown tag <" + tag + "> at 0x" + Integer.toHexString(start));
            }
        }
        if (vertices < 0) throw error(sourceName, "no <vbin> vertex list");

        // MRGL_MAGNIFY 65536, MRGL_VLIST from 0, the vertices, every node's records, MRGL_EOL.
        byte[] bin = new byte[20 + vertexBytes + records.size() + 4];
        putI32(bin, 0, Mrgl.MAGNIFY);
        putI32(bin, 4, 65536);
        putI32(bin, 8, Mrgl.VLIST);
        putI32(bin, 16, vertexBytes / 12);
        System.arraycopy(bytes, vertices, bin, 20, vertexBytes);
        System.arraycopy(records.toByteArray(), 0, bin, 20 + vertexBytes, records.size());
        return new FlyBsp(BinParser.parseBin(bin), nodeCount);
    }

    private static boolean isStructure(String tag) {
        return tag != null && STRUCTURE.contains(tag);
    }

    private static OpenPhotexException error(String sourceName, String message) {
        return OpenPhotexException.error(sourceName + ": " + message);
    }
}
