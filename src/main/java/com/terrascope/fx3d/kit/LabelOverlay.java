package com.terrascope.fx3d.kit;

import javafx.geometry.VPos;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;

import java.util.ArrayList;
import java.util.List;

/**
 * The labels of a 3D scene: plain 2D nodes in a pane that lies over the sub scene. The pane
 * never takes the mouse and never shows more than {@link LabelPlanner#CAP} labels; the nodes are
 * made once and reused.
 */
public final class LabelOverlay extends Pane {

    private final LabelFont font;
    private final List<Tag> tags = new ArrayList<>();
    private final Rectangle clip = new Rectangle();
    private int shown;

    public LabelOverlay(LabelFont font) {
        this.font = font;
        setMouseTransparent(true);
        setPickOnBounds(false);
        setMinSize(0, 0);
        setPrefSize(0, 0);
        setClip(clip);
    }

    /** @param labels most important first, as the planner returns them */
    public void show(List<PlacedLabel> labels) {
        int count = Math.min(labels.size(), LabelPlanner.CAP);
        while (tags.size() < count) {
            Tag tag = new Tag();
            tags.add(tag);
            getChildren().addAll(tag.box, tag.text);
        }
        for (int i = 0; i < count; i++) {
            tags.get(count - 1 - i).show(labels.get(i));
        }
        for (int i = count; i < tags.size(); i++) {
            tags.get(i).hide();
        }
        shown = count;
    }

    /** Labels on screen now. */
    public int shown() {
        return shown;
    }

    @Override
    protected void layoutChildren() {
        clip.setWidth(getWidth());
        clip.setHeight(getHeight());
    }

    private final class Tag {

        private final Rectangle box = new Rectangle();
        private final Text text = new Text();

        Tag() {
            box.setManaged(false);
            box.setArcWidth(2 * PlacedLabel.CORNER);
            box.setArcHeight(2 * PlacedLabel.CORNER);
            text.setManaged(false);
            text.setFont(font.font());
            text.setTextOrigin(VPos.TOP);
        }

        void show(PlacedLabel label) {
            box.setX(label.x());
            box.setY(label.y());
            box.setWidth(label.width());
            box.setHeight(label.height());
            box.setFill(label.style().fill());
            text.setText(label.text());
            text.setFill(label.style().text());
            text.setX(label.x() + PlacedLabel.PADDING_X);
            text.setY(label.y() + PlacedLabel.PADDING_Y);
            box.setVisible(true);
            text.setVisible(true);
        }

        void hide() {
            box.setVisible(false);
            text.setVisible(false);
        }
    }
}
