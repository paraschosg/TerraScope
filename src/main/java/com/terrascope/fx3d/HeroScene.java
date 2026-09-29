package com.terrascope.fx3d;

import javafx.scene.Node;

/** The sign-in screen's visual. Purely decorative: it shows no data. */
public final class HeroScene implements Scene3D {

    private final Node node = Placeholder.of("Hero");

    public HeroScene() {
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
