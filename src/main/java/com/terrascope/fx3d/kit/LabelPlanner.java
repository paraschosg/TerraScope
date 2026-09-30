package com.terrascope.fx3d.kit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Decides which labels a view shows and where. Labels are the largest cost of a frame, so there
 * are never more than {@link #CAP}; small views get fewer. The most important requests are
 * served first, and a label never covers another label, the gateway, this computer or a hub.
 * Places are whole pixels, which keeps the text crisp.
 */
public final class LabelPlanner {

    /** The most labels a view ever shows. */
    public static final int CAP = 40;

    private static final int SMALLEST_BUDGET = 3;
    /** A view of this many pixels or more gets the whole cap. */
    private static final double AREA_OF_FULL_BUDGET = 1280.0 * 800.0 / 1.6;
    private static final int MOST_OBSTACLES = 32;
    private static final int LONGEST_TEXT = 36;
    /** A thing this far outside the view still gets its label, which may reach into the view. */
    private static final double OUTSIDE = 20;
    private static final double EDGE = 2;
    private static final double GAP_BESIDE = 5;
    private static final double GAP_ABOVE = 3;
    private static final double CLEAR_X = 3;
    private static final double CLEAR_Y = 1;

    private static final Comparator<Candidate> MOST_IMPORTANT_FIRST = Comparator
            .comparingInt((Candidate candidate) -> candidate.request.priority())
            .thenComparingDouble(candidate -> candidate.depth)
            .thenComparing(candidate -> candidate.request.key());

    private final TextMeasure measure;

    public LabelPlanner(TextMeasure measure) {
        this.measure = measure;
    }

    /** The number of labels a view of this size may show. */
    public static int budgetFor(double width, double height) {
        if (!(width > 0) || !(height > 0)) {
            return 0;
        }
        double share = width * height / AREA_OF_FULL_BUDGET;
        return (int) Math.clamp(Math.floor(CAP * share), SMALLEST_BUDGET, CAP);
    }

    /**
     * @param budget the most labels to place; more than {@link #CAP} counts as the cap
     * @return the placed labels, most important first; paint them last to first
     */
    public List<PlacedLabel> plan(List<LabelRequest> requests, Projection projection,
                                  double width, double height, int budget) {
        int limit = Math.min(budget, CAP);
        if (limit <= 0 || !(width > 0) || !(height > 0) || requests.isEmpty()) {
            return List.of();
        }
        List<Candidate> candidates = visible(requests, projection, width, height);
        candidates.sort(MOST_IMPORTANT_FIRST);

        List<Box> taken = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.request.priority() <= LabelRequest.LAST_OBSTACLE && taken.size() < MOST_OBSTACLES) {
                taken.add(new Box(candidate.request.key(),
                        candidate.x - candidate.radius, candidate.y - candidate.radius,
                        candidate.x + candidate.radius, candidate.y + candidate.radius));
            }
        }

        List<PlacedLabel> placed = new ArrayList<>();
        Set<String> labelled = new HashSet<>();
        double labelHeight = Math.ceil(measure.lineHeight()) + 2 * PlacedLabel.PADDING_Y;
        for (Candidate candidate : candidates) {
            if (placed.size() >= limit) {
                break;
            }
            LabelRequest request = candidate.request;
            if (labelled.contains(request.key())) {
                continue;
            }
            String text = shortened(request.text());
            if (text.isEmpty()) {
                continue;
            }
            double labelWidth = Math.ceil(measure.width(text)) + 2 * PlacedLabel.PADDING_X;
            Box box = place(candidate, labelWidth, labelHeight, width, height, taken);
            if (box == null) {
                continue;
            }
            taken.add(box);
            labelled.add(request.key());
            placed.add(new PlacedLabel(request.key(), text, request.style(),
                    box.left, box.top, labelWidth, labelHeight));
        }
        return placed;
    }

    /** Text longer than a label should be ends in an ellipsis. */
    public static String shortened(String text) {
        if (text == null) {
            return "";
        }
        String line = text.strip();
        if (line.codePointCount(0, line.length()) <= LONGEST_TEXT) {
            return line;
        }
        int end = line.offsetByCodePoints(0, LONGEST_TEXT - 1);
        return line.substring(0, end).stripTrailing() + "…";
    }

    private static List<Candidate> visible(List<LabelRequest> requests, Projection projection,
                                           double width, double height) {
        List<Candidate> candidates = new ArrayList<>(requests.size());
        for (LabelRequest request : requests) {
            if (!projection.project(request.x(), request.y(), request.z())) {
                continue;
            }
            double x = projection.screenX();
            double y = projection.screenY();
            boolean inView = x >= -OUTSIDE && y >= -OUTSIDE && x <= width + OUTSIDE && y <= height + OUTSIDE;
            if (!inView) {
                continue;
            }
            candidates.add(new Candidate(request, x, y, projection.depth(),
                    request.radius() * projection.pixelsPerUnit()));
        }
        return candidates;
    }

    private static Box place(Candidate candidate, double labelWidth, double labelHeight,
                             double width, double height, List<Box> taken) {
        LabelRequest request = candidate.request;
        boolean rightOnly = request.priority() >= LabelRequest.HOST && !request.pinned();
        int anchors = rightOnly ? 1 : 4;
        for (int anchor = 0; anchor < anchors; anchor++) {
            double left;
            double top;
            switch (anchor) {
                case 0 -> {
                    left = candidate.x + candidate.radius + GAP_BESIDE;
                    top = candidate.y - labelHeight / 2;
                }
                case 1 -> {
                    left = candidate.x - candidate.radius - GAP_BESIDE - labelWidth;
                    top = candidate.y - labelHeight / 2;
                }
                case 2 -> {
                    left = candidate.x - labelWidth / 2;
                    top = candidate.y + candidate.radius + GAP_ABOVE;
                }
                default -> {
                    left = candidate.x - labelWidth / 2;
                    top = candidate.y - candidate.radius - GAP_ABOVE - labelHeight;
                }
            }
            left = Math.round(left);
            top = Math.round(top);
            if (left < EDGE || top < EDGE || left + labelWidth > width - EDGE || top + labelHeight > height - EDGE) {
                continue;
            }
            Box box = new Box(request.key(), left, top, left + labelWidth, top + labelHeight);
            if (isFree(box, taken)) {
                return box;
            }
        }
        if (!request.pinned()) {
            return null;
        }
        double left = Math.round(clampInto(candidate.x + candidate.radius + GAP_BESIDE, labelWidth, width));
        double top = Math.round(clampInto(candidate.y - labelHeight / 2, labelHeight, height));
        return new Box(request.key(), left, top, left + labelWidth, top + labelHeight);
    }

    private static double clampInto(double start, double size, double available) {
        double last = available - EDGE - size;
        if (last < EDGE) {
            return EDGE;
        }
        return Math.clamp(start, EDGE, last);
    }

    private static boolean isFree(Box box, List<Box> taken) {
        for (Box other : taken) {
            if (other.key.equals(box.key)) {
                continue;
            }
            boolean apart = box.left >= other.right + CLEAR_X
                    || box.right + CLEAR_X <= other.left
                    || box.top >= other.bottom + CLEAR_Y
                    || box.bottom + CLEAR_Y <= other.top;
            if (!apart) {
                return false;
            }
        }
        return true;
    }

    private record Candidate(LabelRequest request, double x, double y, double depth, double radius) {
    }

    private record Box(String key, double left, double top, double right, double bottom) {
    }
}
