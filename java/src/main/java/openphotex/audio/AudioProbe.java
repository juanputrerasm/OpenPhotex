package openphotex.audio;

import static openphotex.internal.Bytes.at;
import static openphotex.internal.Bytes.u32;

/**
 * Sound files by their first bytes: RIFF WAVE, Ogg (Vorbis or Opus) and MPEG audio. Nothing is decoded. Ports
 * {@code src/audio/probe.ts}, which describes the headers.
 */
public final class AudioProbe {
    private AudioProbe() {}

    private static final int[] MPEG1_RATES = {44100, 48000, 32000};

    /** The format of a sound file, or null when it is none of WAV, Ogg and MP3. */
    public static AudioFormat detectAudioFormat(byte[] bytes) {
        if (has(bytes, 0, "RIFF") && has(bytes, 8, "WAVE")) return AudioFormat.WAV;
        if (has(bytes, 0, "OggS")) return AudioFormat.OGG;
        return mp3FrameAt(bytes, id3End(bytes)) != null ? AudioFormat.MP3 : null;
    }

    /** The rate, in samples per second, the file was made at; null when it cannot be read. */
    public static Long audioSampleRate(byte[] bytes) {
        AudioFormat format = detectAudioFormat(bytes);
        if (format == null) return null;
        return switch (format) {
            case WAV -> wavRate(bytes);
            case OGG -> oggRate(bytes);
            case MP3 -> mp3FrameAt(bytes, id3End(bytes));
        };
    }

    private static boolean has(byte[] bytes, long at, String text) {
        if (at + text.length() > bytes.length) return false;
        for (int i = 0; i < text.length(); i++) {
            if (bytes[(int) at + i] != text.charAt(i)) return false;
        }
        return true;
    }

    /** The word at {@code at}, or null for 0. */
    private static Long rate(byte[] bytes, long at) {
        long rate = u32(bytes, at);
        return rate == 0 ? null : (Long) rate;
    }

    private static Long wavRate(byte[] bytes) {
        for (long at = 12; at + 8 <= bytes.length; ) {
            if (has(bytes, at, "fmt ")) return at + 16 <= bytes.length ? rate(bytes, at + 12) : null;
            long size = u32(bytes, at + 4);
            at += 8 + size + (size & 1);
        }
        return null;
    }

    private static Long oggRate(byte[] bytes) {
        if (bytes.length < 27) return null;
        int packet = 27 + (bytes[26] & 0xFF);
        if (at(bytes, packet, -1) == 1 && has(bytes, packet + 1, "vorbis") && packet + 16 <= bytes.length) return rate(bytes, packet + 12);
        return has(bytes, packet, "OpusHead") ? 48000L : null;
    }

    /** Where the audio starts: after an ID3v2 tag, or 0. */
    private static int id3End(byte[] bytes) {
        if (!has(bytes, 0, "ID3") || bytes.length < 10) return 0;
        int size = (bytes[6] & 0x7F) << 21 | (bytes[7] & 0x7F) << 14 | (bytes[8] & 0x7F) << 7 | (bytes[9] & 0x7F);
        return 10 + size + ((bytes[5] & 0x10) != 0 ? 10 : 0);
    }

    /** The sample rate of an MPEG audio frame header at {@code at}, or null when there is none. */
    private static Long mp3FrameAt(byte[] bytes, int at) {
        if (at + 4 > bytes.length) return null;
        int b1 = bytes[at + 1] & 0xFF;
        int b2 = bytes[at + 2] & 0xFF;
        if ((bytes[at] & 0xFF) != 0xFF || (b1 & 0xE0) != 0xE0) return null;
        int version = b1 >> 3 & 3;
        int layer = b1 >> 1 & 3;
        int rate = b2 >> 2 & 3;
        int bitrate = b2 >> 4;
        if (version == 1 || layer == 0 || rate == 3 || bitrate == 15) return null;
        int base = MPEG1_RATES[rate];
        return (long) (version == 3 ? base : version == 2 ? base / 2 : base / 4);
    }
}
