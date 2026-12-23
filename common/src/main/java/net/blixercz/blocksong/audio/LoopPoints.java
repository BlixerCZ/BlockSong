package net.blixercz.blocksong.audio;

/**
 * The part of a song that repeats. The song starts from its beginning, plays up to the end point and goes on
 * from the start point, again and again.
 *
 * @param startMs milliseconds from the beginning of the song
 * @param endMs   milliseconds from the beginning of the song, or infinity for its end
 */
public record LoopPoints(double startMs, double endMs) {
    /** Jumping back more often would be a buzz rather than music, and every jump costs time. */
    public static final double MIN_LENGTH_MS = 100;

    /** From the beginning to the end. */
    public static final LoopPoints WHOLE_SONG = new LoopPoints(0, Double.POSITIVE_INFINITY);

    /** These points without the ones that lie outside of a song with the given length. */
    LoopPoints within(double songMs) {
        if (startMs > songMs - MIN_LENGTH_MS) {
            return WHOLE_SONG;
        }
        return endMs > songMs ? new LoopPoints(startMs, Double.POSITIVE_INFINITY) : this;
    }
}
