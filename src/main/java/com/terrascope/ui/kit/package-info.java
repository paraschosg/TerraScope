/**
 * The shared UI kit: one way to do each common thing, styled by {@code theme.css} (docs/DESIGN.md).
 *
 * <table>
 *   <caption>Which class for what</caption>
 *   <tr><td>Buttons</td><td>{@link com.terrascope.ui.kit.Buttons}: primary (one per screen), secondary,
 *       ghost, danger, icon-only with tooltip; {@code asStop} while work runs</td></tr>
 *   <tr><td>Icons, glyphs, marks</td><td>{@link com.terrascope.ui.kit.Icon} + {@link com.terrascope.ui.kit.Icons};
 *       {@link com.terrascope.ui.kit.Glyph} for protocol families; {@link com.terrascope.ui.kit.StateMark}
 *       for shape + word states and port states</td></tr>
 *   <tr><td>Surfaces</td><td>{@link com.terrascope.ui.kit.Card} (with loading, empty, error),
 *       {@link com.terrascope.ui.kit.StatStrip}, {@link com.terrascope.ui.kit.Drawer},
 *       {@link com.terrascope.ui.kit.Toolbars}, {@link com.terrascope.ui.kit.Legend}</td></tr>
 *   <tr><td>States</td><td>{@link com.terrascope.ui.kit.StatePane} (content / loading / empty / error,
 *       {@code load(...)}), {@link com.terrascope.ui.kit.EmptyState}, {@link com.terrascope.ui.kit.LoadingIndicator},
 *       {@link com.terrascope.ui.kit.Banner}, {@link com.terrascope.ui.kit.Problem}</td></tr>
 *   <tr><td>Inputs</td><td>{@link com.terrascope.ui.kit.FormField} (label, help, error, valid),
 *       {@link com.terrascope.ui.kit.SegmentedControl}, {@link com.terrascope.ui.kit.Switch},
 *       {@link com.terrascope.ui.kit.Choices}</td></tr>
 *   <tr><td>Data</td><td>{@link com.terrascope.ui.kit.Tables} (standard 32, dense 26, packet 22; mono and
 *       numeric columns), {@link com.terrascope.ui.kit.Chip}, {@link com.terrascope.ui.kit.Formats}</td></tr>
 *   <tr><td>Dialogs</td><td>{@link com.terrascope.ui.kit.DialogBox} shown through {@code UiContext.dialogs()}</td></tr>
 *   <tr><td>Background work</td><td>{@link com.terrascope.ui.kit.UiWork} ({@code Scope} per view, closed in
 *       {@code dispose()})</td></tr>
 *   <tr><td>Motion</td><td>{@link com.terrascope.ui.kit.Motion}: tiers, curves, reduced motion</td></tr>
 *   <tr><td>Colour outside CSS</td><td>{@link com.terrascope.ui.kit.Palette} (Canvas, terminal); never raw hex
 *       in screens</td></tr>
 * </table>
 *
 * <p>Everything here is created and used on the JavaFX thread unless its Javadoc says otherwise.
 * Screens may ship their own stylesheet using only {@code -ts-*} tokens.
 */
package com.terrascope.ui.kit;
