package com.terrascope.ui.capture;

import com.terrascope.ids.packet.Decoder;
import com.terrascope.ids.packet.Packet;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.model.system.SystemUnits;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.InventoryService;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.service.PacketStore;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.StatePane;
import com.terrascope.ui.kit.UiWork;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The capture's traffic as flows: which devices used which services to reach where, sized by bytes
 * ({@link SankeyChart}). Destinations are named from the DNS answers in the capture itself and
 * devices from the inventory, so the picture reads "desk-pc → HTTPS → googlevideo.com" rather than
 * addresses. Refreshes every few seconds while shown and the capture runs. JavaFX thread.
 */
final class FlowsPane {

    static final int CONVERSATIONS = 2_000;
    /** Packets read for DNS names per refresh, so a huge file does not stall the view. */
    static final int NAME_BATCH = 200_000;
    static final Duration LIVE_REFRESH = Duration.seconds(3);

    private final UiWork.Scope work;
    private final InventoryService inventory;
    private final NetworkInfoService network;
    private final SankeyChart chart = new SankeyChart();
    private final Label caption = new Label();
    private final StatePane body = new StatePane();
    private final VBox root;
    private final Timeline ticker;
    private final Map<String, String> dnsNames = new ConcurrentHashMap<>();

    private CaptureSession session;
    private Collection<String> localAddresses = List.of();
    private String filter = "";
    private volatile int scanned;
    private UiWork.Handle inFlight;
    private boolean shown;
    private boolean live;
    private FlowModel.Flows last;

    FlowsPane(UiWork.Scope work, InventoryService inventory, NetworkInfoService network) {
        this.work = work;
        this.inventory = inventory;
        this.network = network;
        caption.getStyleClass().add("ts-caption");
        caption.setWrapText(true);
        VBox.setVgrow(chart, Priority.ALWAYS);
        VBox content = new VBox(10, caption, chart);
        content.getStyleClass().add("ts-capture-flows");
        VBox.setVgrow(content, Priority.ALWAYS);
        body.setContent(content);
        VBox.setVgrow(body, Priority.ALWAYS);
        root = new VBox(body);
        root.setMinSize(0, 0);
        ticker = new Timeline(new KeyFrame(LIVE_REFRESH, e -> refresh()));
        ticker.setCycleCount(Animation.INDEFINITE);
        body.showEmpty(new EmptyState(Icon.SHARE_2, "No traffic yet", "Start a capture or open a file to see where traffic goes."));
    }

    Node node() {
        return root;
    }

    void setSession(CaptureSession session, boolean live, Collection<String> localAddresses) {
        if (inFlight != null) {
            inFlight.close();
            inFlight = null;
        }
        this.session = session;
        this.live = live;
        this.localAddresses = List.copyOf(localAddresses);
        dnsNames.clear();
        scanned = 0;
        last = null;
        chart.show(new FlowModel.Flows(List.of(), List.of(), List.of(), List.of(), 0));
        updateTicker();
        if (shown) {
            refresh();
        }
    }

    void setLive(boolean live) {
        this.live = live;
        updateTicker();
        if (shown) {
            refresh();
        }
    }

    void setFilter(String displayFilter) {
        filter = displayFilter == null ? "" : displayFilter;
        if (shown) {
            refresh();
        }
    }

    void setShown(boolean shown) {
        this.shown = shown;
        updateTicker();
        if (shown) {
            refresh();
        }
    }

    void dispose() {
        ticker.stop();
        if (inFlight != null) {
            inFlight.close();
        }
    }

    private void updateTicker() {
        if (shown && live && session != null) {
            ticker.play();
        } else {
            ticker.stop();
        }
    }

    void refresh() {
        CaptureSession s = session;
        if (s == null || inFlight != null && !inFlight.done()) {
            return;
        }
        if (last == null) {
            body.showLoading("Working out where the traffic goes");
        }
        String expression = filter;
        Collection<String> local = localAddresses;
        inFlight = work.run(() -> {
            harvestNames(s.packets());
            List<ConversationStat> conversations = s.analysis().conversations(expression, CONVERSATIONS);
            Map<String, String> devices = new HashMap<>();
            for (Device d : inventory.devices("")) {
                if (d.address() != null) {
                    devices.put(d.address(), d.displayName());
                }
            }
            return FlowModel.build(conversations, local, Map.copyOf(dnsNames), devices, (port, tcp) ->
                    network.serviceName(port, tcp ? TransportProtocol.TCP : TransportProtocol.UDP).orElse(null));
        }, flows -> {
            if (s != session) {
                return;
            }
            last = flows;
            if (flows.empty()) {
                body.showEmpty(new EmptyState(Icon.SHARE_2, "No traffic to show",
                        filter.isBlank() ? "The capture has no IP traffic yet." : "No IP traffic matches the filter."));
                return;
            }
            body.showContent();
            chart.show(flows);
            caption.setText(SystemUnits.bytes(flows.bytes()) + " between " + flows.sources().size()
                    + (flows.sources().size() == 1 ? " device" : " devices") + " and " + flows.destinations().size()
                    + " destinations" + (filter.isBlank() ? "" : " (filter: " + filter + ")")
                    + ". Names come from the DNS answers in this capture and from your device list. "
                    + "Hover a band or a box for its size.");
        });
    }

    /** Learns address → name from DNS answers in packets not read yet. Background thread. */
    private void harvestNames(PacketStore store) {
        int size = store.size();
        int end = Math.min(size, scanned + NAME_BATCH);
        for (int i = scanned; i < end; i++) {
            Packet p = Decoder.decode(store.bytes(i), 0, Decoder.Link.AUTO);
            if (p.dns && p.dnsResponse && p.dnsQuery != null) {
                for (String address : p.dnsAnswers) {
                    dnsNames.putIfAbsent(address, p.dnsQuery);
                }
            }
        }
        scanned = end;
    }

    // For tests -----------------------------------------------------------------------------------

    FlowModel.Flows flows() {
        return last;
    }

    SankeyChart chart() {
        return chart;
    }
}
