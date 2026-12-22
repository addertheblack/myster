package com.myster.tracker;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.general.util.MapPreferences;
import com.myster.net.MysterAddress;
import com.myster.type.MysterType;

class TestMysterTypeServerList {
    @Test
    void countsOnlyTriedUpServersBeforeLimiting() throws Exception {
        var type = new MysterType(new byte[16]);
        var list = new MysterTypeServerList(type, mock(MysterServerPool.class), new MapPreferences(), _ -> {});
        for (int i = 1; i <= 4; i++) {
            var server = mock(MysterServer.class);
            when(server.getIdentity()).thenReturn(new MysterAddressIdentity(
                    MysterAddress.createMysterAddress("127.0.0." + i)));
            when(server.isUp()).thenReturn(i > 1);
            when(server.isUntried()).thenReturn(i == 2);
            list.addIP(server);
        }
        assertEquals(0, list.getTop(0).length);
        assertEquals(1, list.getTop(1).length);
        assertEquals(2, list.getTop(100).length);
        assertTrue(Arrays.stream(list.getTop(100)).allMatch(s -> s.isUp() && !s.isUntried()));
    }
}
