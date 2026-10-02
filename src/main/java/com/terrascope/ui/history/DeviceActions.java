package com.terrascope.ui.history;

import com.terrascope.model.inventory.Device;
import com.terrascope.ui.kit.DialogBox;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.UiContext;
import javafx.application.Platform;
import javafx.scene.control.TextField;

import java.util.function.Consumer;

/**
 * The device actions History and Topology share: Rename, Mark as known, Forget. Each runs its
 * service call through the screen's {@link UiWork.Scope}; the inventory then publishes
 * {@code RecordsChanged(DEVICES)} and both screens reload. Call on the JavaFX thread.
 */
public final class DeviceActions {

    private DeviceActions() {
    }

    /** The Rename dialog: one field, prefilled with the current label. */
    public static DialogBox rename(UiContext ui, UiWork.Scope work, Device device, Consumer<Device> done) {
        TextField name = new TextField(device.label() == null ? "" : device.label());
        name.setPromptText(device.hostname() != null ? device.hostname() : device.address());
        FormField field = new FormField("Name", name);
        field.setHelp("Leave it empty to use the name the network reports.");
        DialogBox box = new DialogBox("Rename " + device.displayName())
                .content(field);
        box.cancel("Cancel");
        box.confirm("Rename", () -> {
            String label = name.getText() == null ? "" : name.getText().strip();
            work.run(() -> ui.app().inventory().describe(device.id(), label.isEmpty() ? null : label, device.notes()),
                    renamed -> {
                        if (done != null) {
                            done.accept(renamed);
                        }
                    });
        });
        box.show(ui.dialogs(), true);
        Platform.runLater(() -> {
            name.requestFocus();
            name.selectAll();
        });
        return box;
    }

    public static void markKnown(UiContext ui, UiWork.Scope work, Device device, Consumer<Device> done) {
        work.run(() -> ui.app().inventory().markKnown(device.id()), known -> {
            if (done != null) {
                done.accept(known);
            }
        });
    }

    /** Asks first: "Forget desk-pc.lan?" */
    public static DialogBox forget(UiContext ui, UiWork.Scope work, Device device, Runnable done) {
        DialogBox box = new DialogBox("Forget " + device.displayName() + "?")
                .text(device.address() + " and everything recorded about it, including when it was seen, will be "
                        + "removed from your account. It comes back as a new device if a scan finds it again. "
                        + "This cannot be undone.");
        box.cancel("Cancel");
        box.confirmDanger("Forget device", () -> work.run(() -> ui.app().inventory().forget(device.id()), () -> {
            ui.toasts().info("Forgot " + device.displayName() + ".");
            if (done != null) {
                done.run();
            }
        }));
        box.show(ui.dialogs(), true);
        return box;
    }
}
