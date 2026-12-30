package openphotex.nocturne;

import java.util.Arrays;
import java.util.List;
import openphotex.internal.Js;

/** Nocturne's cloth ({@code .CTH}). Ports {@code src/nocturne/cth.ts}. */
public final class NocturneCth {
    private NocturneCth() {}

    /** @param values the numbers after the name; NaN for one that cannot be read */
    public record CollisionBone(String name, double[] values) {}

    /** {@code windArea} and {@code momentOfInertia} are 0 in the original six-property dialect. */
    public record CthCloth(
            int version, String model, double weight, double gravity, double dampen, double spring, double bodyFriction, double floorFriction,
            double windArea, double momentOfInertia, double transparency, boolean doubleSided, int[] lockedVertices,
            List<CollisionBone> collisionBones) {}

    /** The next line must be this bare word: CTH labels are not {@code //} comments. */
    private static void expect(NocturneText r, String label) {
        String got = r.next(label);
        if (!Js.lower(got).equals(Js.lower(label))) throw r.error(": expected '" + label + "', got '" + got + "'.");
    }

    /** @param name for the error messages */
    public static CthCloth parseCth(byte[] bytes, String name) {
        NocturneText r = NocturneText.dataLines(bytes, name);
        expect(r, "version");
        long version = r.count("version");
        if (version < 1 || version > 3) throw r.error(": unsupported CTH version " + version + ".");
        expect(r, "model");
        String model = r.next("model");
        r.next("physical-property labels");
        double[] p = r.nums("physical properties");
        if (p.length != 6 && p.length != 8) throw r.error(": expected six or eight physical properties.");
        p = Arrays.copyOf(p, 8);
        expect(r, "transparency");
        double transparency = r.number("transparency");
        boolean doubleSided = false;
        if (version >= 2) {
            expect(r, "doubleSided");
            doubleSided = r.flag("double-sided flag");
        }
        expect(r, "lockedVertexCount");
        double lockedCount = NocturneText.arrayLength(r.count("locked vertex count"));
        expect(r, "lockedVertexList");
        int[] lockedVertices = r.counts("locked vertex", lockedCount);
        expect(r, "collideBoneCount");
        List<CollisionBone> bones = NocturneText.list(r.count("collision bone count"), () -> {
            List<String> v = NocturneText.csv(r.next("collision bone"));
            return new CollisionBone(NocturneText.unquote(v.get(0)), v.stream().skip(1).mapToDouble(Js::number).toArray());
        });
        r.done();
        return new CthCloth((int) version, model, p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], transparency, doubleSided, lockedVertices, bones);
    }
}
