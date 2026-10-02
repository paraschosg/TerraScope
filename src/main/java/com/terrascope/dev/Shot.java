package com.terrascope.dev;

import javafx.scene.Node;

/**
 * One picture for {@link SnapshotHarness}. {@link #build} makes the node on the JavaFX thread;
 * {@link #prepare} then runs off the JavaFX thread to bring the moment about: advance sample
 * time, start a scan, wait for a load. Register with {@link Shots#register}.
 *
 * <pre>
 *   Shots.register("scanner-halfway", 1440, 900, new Shot() {
 *       public Node build(ShotContext c) { return c.shell(ViewIds.SCANNER).node(); }
 *       public void prepare(ShotContext c) throws Exception {
 *           c.startSampleScan("192.168.1.0/24");
 *           c.advance(Duration.ofSeconds(4));
 *       }
 *   });
 * </pre>
 */
@FunctionalInterface
public interface Shot {

    /** On the JavaFX thread: the node to render. It is put in a window-less scene with the theme. */
    Node build(ShotContext context) throws Exception;

    /** Off the JavaFX thread, after the first layout. Default: nothing. */
    default void prepare(ShotContext context) throws Exception {
    }
}
