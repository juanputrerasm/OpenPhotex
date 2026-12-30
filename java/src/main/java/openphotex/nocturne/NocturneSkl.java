package openphotex.nocturne;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Nocturne's skeletons and their motions ({@code .SKL}, the text dialects). Ports {@code src/nocturne/skl.ts}. */
public final class NocturneSkl {
    private NocturneSkl() {}

    /** @param parent -1 for the root; NaN when it cannot be read */
    public record SklBone(String name, double parent) {}

    /**
     * A named range of frames and the ways out of it.
     *
     * @param exitForward three values, as {@code exitForwardCommand}; {@code exitBackward} has two
     * @param transitions six values each
     * @param signals two values each
     * @param markers empty before motion-list version 2
     */
    public record SklMotion(
            String name, double fps, double state, double frameStart, double frameCount, double[] exitForward, double[] exitForwardCommand,
            double[] exitBackward, List<double[]> transitions, List<double[]> signals, double[] markers) {}

    /**
     * @param rotations four values a bone, bone by bone within each frame
     * @param rootOffsets three values a frame
     * @param cancelledMovement one value a frame
     * @param referenceOrigins three values a bone; empty before version 3
     */
    public record SklSkeleton(
            int version, double boneCount, double frameCount, List<SklBone> bones, float[] rotations, float[] rootOffsets,
            float[] cancelledMovement, long motionListVersion, List<String> states, List<SklMotion> motions, float[] referenceOrigins) {}

    /** @param name for the error messages */
    public static SklSkeleton parseSkl(byte[] bytes, String name) {
        NocturneText r = NocturneText.dataLines(bytes, name);
        long version = r.count("version");
        if (version < 2 || version > 3) throw r.error(": unsupported text SKL version " + version + ".");
        double[] counts = r.nums("counts", 2);
        double boneCount = counts[0];
        double frameCount = counts[1];
        List<SklBone> bones = new ArrayList<>();
        NocturneText.list(boneCount, () -> {
            List<String> v = NocturneText.csv(r.next("bone " + bones.size()));
            return bones.add(new SklBone(NocturneText.unquote(v.get(0)), NocturneText.number(v, 1)));
        });
        float[] rotations = NocturneText.floats(r.rows("bone rotation", frameCount * boneCount * 4, 4));
        float[] rootOffsets = NocturneText.floats(r.rows("root offset", frameCount * 3, 3));
        float[] cancelledMovement = r.values("cancelled movement", frameCount);
        long motionListVersion = r.count("motion-list version");
        List<String> states = NocturneText.list(r.count("state count"), () -> NocturneText.unquote(r.next("state")));
        long motionCount = r.count("motion count");
        List<SklMotion> motions = new ArrayList<>();
        for (int i = 0; i < motionCount; i++) motions.add(motion(r, i, motionListVersion));
        float[] referenceOrigins = NocturneText.floats(r.rows("reference bone origin", version >= 3 ? boneCount * 3 : 0, 3));
        r.done();
        return new SklSkeleton((int) version, boneCount, frameCount, bones, rotations, rootOffsets, cancelledMovement, motionListVersion, states,
                motions, referenceOrigins);
    }

    private static SklMotion motion(NocturneText r, int i, long motionListVersion) {
        List<String> h = NocturneText.csv(r.next("motion " + i));
        double[] exitForward = r.nums("forward exit", 3);
        double[] exitForwardCommand = r.nums("forward exit command", 3);
        double[] exitBackward = r.nums("backward exit", 2);
        List<double[]> transitions = NocturneText.list(r.count("transition count"), () -> r.nums("transition", 6));
        List<double[]> signals = NocturneText.list(r.count("signal count"), () -> r.nums("signal", 2));
        double[] markers = {};
        if (motionListVersion >= 2) {
            double[] v = NocturneText.spaced(r.next("marker count and list"));
            // A count that is not one never equals the list's length.
            if (v[0] != v.length - 1) throw r.error(": invalid marker list.");
            markers = Arrays.copyOfRange(v, 1, v.length);
        }
        return new SklMotion(NocturneText.unquote(h.get(0)), NocturneText.number(h, 1), NocturneText.number(h, 2), NocturneText.number(h, 3),
                NocturneText.number(h, 4), exitForward, exitForwardCommand, exitBackward, transitions, signals, markers);
    }
}
