package com.terrascope.ui.kit;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.scene.Node;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

import java.util.Locale;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * Dense, virtualised tables as DESIGN §E wants them: fixed cell size, no zebra, header in
 * {@code ts-label} upper case, numbers right-aligned in mono, long text cut with an ellipsis and
 * shown whole in a tooltip, mono columns as wide as their characters
 * ({@code chars x measured glyph width + 16}).
 *
 * <pre>
 *   TableView&lt;Device&gt; table = Tables.standard(new TableView&lt;&gt;());   // 32 px rows, navigation selection
 *   table.getColumns().addAll(
 *       Tables.text("Device", Device::displayName, 220),
 *       Tables.mono("Address", Device::address, 15),
 *       Tables.number("Ports", d -&gt; d.openPorts().size(), 5));
 *   Tables.placeholder(table, new EmptyState(Icon.CLOCK, "Nothing here yet", "..."));
 * </pre>
 *
 * Packet lists use {@link #packet} and their own row factory (pseudo-classes of
 * {@link Glyph#rowPseudoClass}). Use on the JavaFX thread.
 */
public final class Tables {

    private static final Text MEASURE = new Text();

    private Tables() {
    }

    /** 32 px rows, navigation selection (accent-subtle fill, leading bar, Semibold). */
    public static <S> TableView<S> standard(TableView<S> table) {
        return prepare(table, 32, null);
    }

    /** 26 px rows, data selection (accent fill when focused, n200 when not). */
    public static <S> TableView<S> dense(TableView<S> table) {
        return prepare(table, 26, "ts-table-dense");
    }

    /** 22 px rows for the packet list; style rows with {@code :proto-<family>} and {@code :problem}. */
    public static <S> TableView<S> packet(TableView<S> table) {
        return prepare(table, 22, "ts-packet-table");
    }

    /** Shows {@code empty} when the table has no rows. */
    public static void placeholder(TableView<?> table, Node empty) {
        table.setPlaceholder(empty);
    }

    /** A text column in Segoe UI, ellipsis + tooltip. */
    public static <S> TableColumn<S, String> text(String title, Function<? super S, String> value, double width) {
        TableColumn<S, String> column = column(title, value);
        column.setPrefWidth(width);
        column.setCellFactory(c -> new EllipsisCell<>(Function.identity()));
        return column;
    }

    /** A mono column {@code chars} characters wide (addresses, MACs, ports). */
    public static <S> TableColumn<S, String> mono(String title, Function<? super S, String> value, int chars) {
        TableColumn<S, String> column = column(title, value);
        column.getStyleClass().add("ts-mono");
        fixWidth(column, title, chars);
        column.setCellFactory(c -> new EllipsisCell<>(Function.identity()));
        return column;
    }

    /** A right-aligned mono count, grouped like "12 482". */
    public static <S> TableColumn<S, Number> number(String title, ToLongFunction<? super S> value, int chars) {
        return numeric(title, row -> value.applyAsLong(row), n -> Formats.count(n.longValue()), chars);
    }

    /** A right-aligned mono column with its own formatting (bytes, rates, durations). */
    public static <S, T> TableColumn<S, T> numeric(String title, Function<? super S, T> value,
                                                   Function<? super T, String> format, int chars) {
        TableColumn<S, T> column = column(title, value);
        column.getStyleClass().addAll("ts-mono", "ts-numeric");
        fixWidth(column, title, chars);
        column.setCellFactory(c -> new EllipsisCell<>(format));
        return column;
    }

    /** A column whose cells show a node (a chip, a state mark): {@code cell} builds it from the value. */
    public static <S, T> TableColumn<S, T> graphic(String title, Function<? super S, T> value,
                                                   Function<? super T, Node> cell, double width) {
        TableColumn<S, T> column = column(title, value);
        column.setPrefWidth(width);
        column.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(null);
                setGraphic(empty || item == null ? null : cell.apply(item));
            }
        });
        return column;
    }

    /** Width of {@code chars} Consolas characters at 12 px plus 16 px of cell padding. */
    public static double monoWidth(int chars) {
        return monoWidth(chars, 12);
    }

    public static double monoWidth(int chars, double fontSize) {
        return Math.ceil(chars * glyphWidth(Theme.mono(fontSize))) + 16;
    }

    /**
     * Width of a mono column: its characters, but never narrower than its header
     * ({@code ts-label}, upper case) plus padding.
     */
    public static double columnWidth(String title, int chars) {
        MEASURE.setFont(Font.font(Theme.SEMIBOLD, 11));
        MEASURE.setText(title.toUpperCase(Locale.ROOT));
        double header = Math.ceil(MEASURE.getLayoutBounds().getWidth()) + 16 + 4;
        return Math.max(monoWidth(chars), header);
    }

    /** Measured advance of one character of a monospaced font. */
    public static double glyphWidth(Font font) {
        MEASURE.setFont(font);
        MEASURE.setText("0000000000");
        return MEASURE.getLayoutBounds().getWidth() / 10;
    }

    /** Mono and numeric columns keep their width: other columns give way when space is short. */
    private static void fixWidth(TableColumn<?, ?> column, String title, int chars) {
        double width = columnWidth(title, chars);
        column.setPrefWidth(width);
        column.setMinWidth(width);
    }

    private static <S, T> TableColumn<S, T> column(String title, Function<? super S, T> value) {
        TableColumn<S, T> column = new TableColumn<>(title.toUpperCase(Locale.ROOT));
        column.setCellValueFactory(features -> new ReadOnlyObjectWrapper<>(value.apply(features.getValue())));
        column.setReorderable(false);
        return column;
    }

    private static <S> TableView<S> prepare(TableView<S> table, double rowHeight, String styleClass) {
        table.setFixedCellSize(rowHeight);
        if (styleClass != null && !table.getStyleClass().contains(styleClass)) {
            table.getStyleClass().add(styleClass);
        }
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_LAST_COLUMN);
        if (table.getAccessibleText() == null) {
            table.setAccessibleText("Table");
        }
        return table;
    }

    /** Text cut with an ellipsis; the whole text in a tooltip when it does not fit. */
    static final class EllipsisCell<S, T> extends TableCell<S, T> {
        private final Function<? super T, String> format;

        EllipsisCell(Function<? super T, String> format) {
            this.format = format;
        }

        @Override
        protected void updateItem(T item, boolean empty) {
            super.updateItem(item, empty);
            setGraphic(null);
            setText(empty || item == null ? null : format.apply(item));
            if (empty || item == null) {
                setTooltip(null);
            }
        }

        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            String text = getText();
            if (text == null || text.isEmpty()) {
                if (getTooltip() != null) {
                    setTooltip(null);
                }
                return;
            }
            MEASURE.setFont(getFont());
            MEASURE.setText(text);
            double available = getWidth() - snappedLeftInset() - snappedRightInset();
            boolean cut = MEASURE.getLayoutBounds().getWidth() > available + 0.5;
            if (cut && (getTooltip() == null || !text.equals(getTooltip().getText()))) {
                setTooltip(Tips.create(text));
            } else if (!cut && getTooltip() != null) {
                setTooltip(null);
            }
        }
    }
}
