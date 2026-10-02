package com.terrascope.terminal;

/**
 * One line of text on the terminal screen as the shell wrote it, however many rows of the grid
 * it is wrapped over. The line keeps following what the shell paints into it, also after it has
 * scrolled out of sight.
 */
interface ScreenLine {

    /** What the line shows now, without trailing blanks. */
    String text();

    /** True when both are the same line on the screen, whatever it shows. */
    boolean sameLineAs(ScreenLine other);
}
