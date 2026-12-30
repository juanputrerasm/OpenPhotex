package openphotex.truck;

import java.util.List;
import openphotex.evo.EvoTrk;
import openphotex.evo.EvoTrkParser;

/** A truck or car manifest of any dialect, and telling the dialects apart. Ports {@code src/truck/manifest.ts}. */
public sealed interface TruckManifest {
    /** The dialect family. {@code toString} gives the TypeScript name. */
    enum Kind {
        EVO("evo"),
        CPR_CAR("cpr-car"),
        MTM("mtm");

        private final String text;

        Kind(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    Kind kind();

    /** The manifest: an {@link MtmTrk}, a {@link CprCar} or an {@link EvoTrk}. */
    Record manifest();

    /** An MTM1, MTM2, MTM2.1 or MTM2.2 truck. */
    record Mtm(MtmTrk manifest) implements TruckManifest {
        @Override
        public Kind kind() {
            return Kind.MTM;
        }
    }

    /** A CART Precision Racing car. */
    record Cpr(CprCar manifest) implements TruckManifest {
        @Override
        public Kind kind() {
            return Kind.CPR_CAR;
        }
    }

    /** A 4x4 Evolution vehicle. */
    record Evo(EvoTrk manifest) implements TruckManifest {
        @Override
        public Kind kind() {
            return Kind.EVO;
        }
    }

    /** Which dialect these manifest lines are. Anything not Evo or CPR is read as MTM. */
    static Kind detectTruckManifest(List<String> lines) {
        if (EvoTrkParser.isEvoTrkLines(lines)) return Kind.EVO;
        return CprCar.isCprCarLines(lines) ? Kind.CPR_CAR : Kind.MTM;
    }

    /**
     * Parse any truck or car manifest, whichever dialect it is.
     *
     * @param sourceName the file's name, or null; a {@code .TR2} is only ever MTM2.2
     * @throws openphotex.OpenPhotexException for a {@code .TR2} that is not MTM2.2
     */
    static TruckManifest parseTruckManifest(byte[] input, String sourceName) {
        return parse(TruckCommon.truckManifestLines(input), sourceName);
    }

    /** {@link #parseTruckManifest(byte[], String)} of text already decoded. */
    static TruckManifest parseTruckManifest(String input, String sourceName) {
        return parse(TruckCommon.truckManifestLines(input), sourceName);
    }

    private static TruckManifest parse(List<String> lines, String sourceName) {
        Kind kind = sourceName != null && Tr2.isTr2Name(sourceName) ? Kind.MTM : detectTruckManifest(lines);
        return switch (kind) {
            case EVO -> new Evo(EvoTrkParser.parseEvoTrkLines(lines, sourceName == null ? "manifest" : sourceName));
            case CPR_CAR -> new Cpr(CprCar.parseCprCarLines(lines));
            case MTM -> new Mtm(MtmTrkParser.parseMtmTrkLines(lines, sourceName));
        };
    }
}
