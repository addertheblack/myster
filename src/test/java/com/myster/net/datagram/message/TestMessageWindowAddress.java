package com.myster.net.datagram.message;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.general.thread.PromiseFuture;
import com.myster.net.MysterAddress;
import com.myster.tracker.MysterServer;

class TestMessageWindowAddress {
    @Test
    void resolvesTheSubmittedNameOffTheEventThread() throws Exception {
        var recipient = lookup("localhost:7000").get(5, TimeUnit.SECONDS);
        assertEquals(new MysterAddress(InetAddress.getByName("localhost"), 7000), recipient);
    }

    @ParameterizedTest
    @ValueSource(strings = { "[::1]:0", "0.0.0.0", "[::]:7000" })
    void unusableRecipientFailsTheLookup(String input) throws Exception {
        var lookup = lookup(input);
        var failure = assertThrows(ExecutionException.class, () -> lookup.get(5, TimeUnit.SECONDS));
        assertInstanceOf(UnknownHostException.class, failure.getCause());
    }

    private static PromiseFuture<MysterAddress> lookup(String input) throws Exception {
        var start = new FutureTask<>(() -> {
            var panel = new HeaderPanel(null, MessageWindow.NEW_MESSAGE, _ -> null);
            var field = (JTextField) panel.getComponent(1);
            field.setText(input);
            var pending = panel.resolveAddress();
            field.setText("192.0.2.4");
            return pending;
        });
        SwingUtilities.invokeAndWait(start);
        return start.get();
    }

    @Test
    void keepsSelectedAddressWhenTheFieldShowsAServerName() throws Exception {
        var address = new MysterAddress(InetAddress.ofLiteral("2001:db8::1"), 7000);
        var server = mock(MysterServer.class);
        when(server.getServerName()).thenReturn("Server name");
        var start = new FutureTask<>(() -> {
            var panel = new HeaderPanel(address, MessageWindow.NEW_MESSAGE, _ -> server);
            panel.setAddressEditable(true);
            assertFalse(((JTextField) panel.getComponent(1)).isEditable());
            return panel.resolveAddress();
        });
        SwingUtilities.invokeAndWait(start);
        assertSame(address, start.get().get(5, TimeUnit.SECONDS));
    }
}
