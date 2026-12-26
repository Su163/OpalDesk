package io.github.lengsukq.opaldesk.daemon.sink;

/** One foreground phone view of an existing, specifically authorized output. No audio or transport. */
public interface PhoneOutputPreview extends AutoCloseable {
    boolean isAlive();
    /** True only after a frame from this lease has actually reached the preview Surface. */
    boolean hasFrame();
    @Override void close();
}
