package com.terrascope.terminal;

import com.jediterm.terminal.TerminalCopyPasteHandler;

/** A clipboard of the tests' own, so that no test touches the user's clipboard. */
final class InMemoryClipboard implements TerminalCopyPasteHandler {

    private volatile String contents;

    InMemoryClipboard(String contents) {
        this.contents = contents;
    }

    @Override
    public void setContents(String text, boolean useSystemSelectionClipboardIfAvailable) {
        contents = text;
    }

    @Override
    public String getContents(boolean useSystemSelectionClipboardIfAvailable) {
        return contents;
    }
}
