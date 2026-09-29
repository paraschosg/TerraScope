package com.terrascope.fx3d;

import javafx.scene.Node;

import java.util.function.Consumer;

/** Shows a scan in progress: a sweep, and a mark for every host found. */
public final class ScanProgressScene implements Scene3D {

    private final Node node = Placeholder.of("Scan progress");

    public ScanProgressScene() {
    }

    /** Back to the idle state with no hosts. */
    public void reset() {
    }

    /** The sweep turns while scanning is true. */
    public void setScanning(boolean scanning) {
    }

    /** @param fraction 0..1 */
    public void setProgress(double fraction) {
    }

    /**
     * Marks a host. The position is derived from the address so that the same host always appears
     * in the same place. Repeated calls for one address update its mark.
     *
     * @param openPorts number of open ports known so far
     * @param fresh     true when this account has not seen the device before
     */
    public void hostFound(String address, String label, int openPorts, boolean fresh) {
    }

    /** Highlights the mark of this address; null clears. Does not call the handler. */
    public void select(String address) {
    }

    /** Called with the address when the user clicks a host mark. */
    public void setOnHostSelected(Consumer<String> handler) {
    }

    @Override
    public Node node() {
        return node;
    }

    @Override
    public void play() {
    }

    @Override
    public void pause() {
    }

    @Override
    public void setReducedMotion(boolean reduced) {
    }

    @Override
    public void dispose() {
    }
}
