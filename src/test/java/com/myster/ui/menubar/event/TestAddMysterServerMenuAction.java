package com.myster.ui.menubar.event;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.net.InetAddress;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import com.general.util.AskDialog;
import com.myster.net.MysterAddress;
import com.myster.tracker.Tracker;

class TestAddMysterServerMenuAction {
    @Test
    void acceptsAHostnameFromTheEventThread() throws Exception {
        var tracker = mock(Tracker.class);
        SwingUtilities.invokeAndWait(() -> {
            try (var dialog = mockStatic(AskDialog.class)) {
                dialog.when(() -> AskDialog.simpleAsk(anyString())).thenReturn("localhost:7000");
                new AddMysterServerMenuAction(tracker).actionPerformed(null);
            }
        });
        verify(tracker, timeout(5000)).addIp(new MysterAddress(InetAddress.getByName("localhost"), 7000));
    }
}
