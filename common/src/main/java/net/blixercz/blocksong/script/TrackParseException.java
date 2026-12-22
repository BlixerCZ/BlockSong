package net.blixercz.blocksong.script;

/** A problem in a track file; the message is meant for the script author. */
public final class TrackParseException extends Exception {
    public TrackParseException(String message) {
        super(message);
    }
}
