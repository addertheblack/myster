package com.myster.server.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Optional;

import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.general.mclist.JMCList;
import com.general.util.Timer;
import com.myster.client.ui.ClientWindowProvider;
import com.myster.net.MysterAddress;
import com.myster.net.client.MysterProtocol;
import com.myster.net.datagram.message.MessageWindow;
import com.myster.net.stream.StreamConstants;
import com.myster.server.event.ConnectionManagerEvent;
import com.myster.server.event.ConnectionManagerListener;
import com.myster.server.event.ServerContext;
import com.myster.server.event.ServerDownloadDispatcher;
import com.myster.ui.MysterFrameContext;

class TestDownloadInfoPanel {
    @Test
    void actionsUseEventAddressAndSkipMissingPeers() throws Exception {
        var address = spy(new MysterAddress(InetAddress.ofLiteral("2001:db8::1"), 7000));
        doReturn("Display name").when(address).toString();
        var context = mock(MysterFrameContext.class);
        var provider = mock(ClientWindowProvider.class);
        when(context.clientWindowProvider()).thenReturn(provider);
        var server = mock(ServerContext.class);

        SwingUtilities.invokeAndWait(() -> {
            var recipients = new ArrayList<Object>();
            // Avoid the repeating repaint timer and native message windows.
            try (var timers = mockConstruction(Timer.class);
                 var messages = mockConstruction(MessageWindow.class,
                         (_, call) -> recipients.add(call.arguments().get(2)))) {
                var panel = new DownloadInfoPanel(server, context, mock(MysterProtocol.class));
                panel.inited();
                var listener = ArgumentCaptor.forClass(ConnectionManagerListener.class);
                verify(server).addConnectionManagerListener(listener.capture());
                listener.getValue().sectionEventConnect(download(address));
                listener.getValue().sectionEventConnect(download(null));

                var scroll = (JScrollPane) panel.getComponent(0);
                var list = (JMCList<?>) scroll.getViewport().getView();
                assertEquals("Display name", list.getMCListItem(0).getValueOfColumn(0).toString());
                assertEquals("?", list.getMCListItem(1).getValueOfColumn(0).toString());
                list.select(0);
                list.select(1);
                var buttons = (JPanel) panel.getComponent(1);
                for (var component : buttons.getComponents()) {
                    if (component instanceof JButton button &&
                            ("Browse Files".equals(button.getText()) || "Instant Message".equals(button.getText()))) {
                        button.doClick(0);
                    }
                }

                verify(provider).openWindow(same(address), eq(Optional.empty()), eq(Optional.empty()), eq(Optional.empty()));
                verifyNoMoreInteractions(provider);
                assertEquals(1, recipients.size());
                assertSame(address, recipients.getFirst());
                verify(messages.constructed().getFirst()).setVisible(true);
            }
        });
    }

    private static ConnectionManagerEvent download(MysterAddress address) {
        return new ConnectionManagerEvent(address, StreamConstants.MULTI_SOURCE_DOWNLOAD_SECTION_NUMBER,
                new ServerDownloadDispatcher());
    }
}
