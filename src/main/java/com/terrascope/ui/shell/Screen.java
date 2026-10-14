package com.terrascope.ui.shell;

import com.terrascope.ui.account.AccountView;
import com.terrascope.ui.capture.CaptureView;
import com.terrascope.ui.dashboard.DashboardView;
import com.terrascope.ui.history.HistoryView;
import com.terrascope.ui.ids.IdsView;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.nearby.NearbyView;
import com.terrascope.ui.scan.ScannerView;
import com.terrascope.ui.terminal.TerminalView;
import com.terrascope.ui.processes.ProcessesView;
import com.terrascope.ui.system.SystemView;
import com.terrascope.ui.web.WebCheckView;
import com.terrascope.ui.topology.TopologyView;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * A screen as the shell knows it before it exists: id, navigation label, icon and the public
 * constructor. {@link #ALL} is the navigation order and the order of Ctrl+1..9 and Ctrl+0 for the tenth; later screens have no digit.
 *
 * @param create builds the view; called once per session, on the JavaFX thread
 */
public record Screen(String id, String label, Icon icon, Function<UiContext, View> create) {

    public Screen {
        Objects.requireNonNull(id);
        Objects.requireNonNull(label);
        Objects.requireNonNull(icon);
        Objects.requireNonNull(create);
    }

    public static final List<Screen> ALL = List.of(
            new Screen(ViewIds.DASHBOARD, "Dashboard", Icon.GRID, DashboardView::new),
            new Screen(ViewIds.SCANNER, "Scanner", Icon.CROSSHAIR, ScannerView::new),
            new Screen(ViewIds.CAPTURE, "Capture", Icon.ACTIVITY, CaptureView::new),
            new Screen(ViewIds.IDS, "Intrusion detection", Icon.SHIELD, IdsView::new),
            new Screen(ViewIds.TOPOLOGY, "Topology", Icon.SHARE_2, TopologyView::new),
            new Screen(ViewIds.NEARBY, "Nearby networks", Icon.WIFI, NearbyView::new),
            new Screen(ViewIds.WEB, "Web check", Icon.GLOBE, WebCheckView::new),
            new Screen(ViewIds.SYSTEM, "System", Icon.MONITOR, SystemView::new),
            new Screen(ViewIds.PROCESSES, "Processes", Icon.CPU, ProcessesView::new),
            new Screen(ViewIds.TERMINAL, "Terminal", Icon.TERMINAL, TerminalView::new),
            new Screen(ViewIds.HISTORY, "History & Devices", Icon.CLOCK, HistoryView::new),
            new Screen(ViewIds.ACCOUNT, "Account & Settings", Icon.SETTINGS, AccountView::new));
}
