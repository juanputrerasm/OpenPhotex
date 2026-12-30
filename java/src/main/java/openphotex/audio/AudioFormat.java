package openphotex.audio;

/** The sound file formats {@link AudioProbe} tells apart. */
public enum AudioFormat {
    WAV("wav"),
    OGG("ogg"),
    MP3("mp3");

    private final String text;

    AudioFormat(String text) {
        this.text = text;
    }

    @Override
    public String toString() {
        return text;
    }
}
