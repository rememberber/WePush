package com.fangxuele.wepush.next.service.app;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PortableStdinControlTest {
    @Test
    void controlIsExplicitlyOptInAndStandaloneOnly() {
        assertTrue(PortableStdinControl.enabled("true", "standalone"));
        assertFalse(PortableStdinControl.enabled(null, "standalone"));
        assertFalse(PortableStdinControl.enabled("false", "standalone"));
        assertFalse(PortableStdinControl.enabled("true", "server"));
        assertFalse(PortableStdinControl.enabled("true", null));
    }

    @Test
    void commandEofAndBrokenPipeCloseExactlyOnce() {
        AtomicInteger closes = new AtomicInteger();
        for (String contents : new String[]{"ignored\nshutdown\nignored\n", "", "ignored\n"}) {
            PortableStdinControl.awaitShutdown(
                    new ByteArrayInputStream(contents.getBytes(StandardCharsets.UTF_8)), closes::incrementAndGet);
        }
        PortableStdinControl.awaitShutdown(new InputStream() {
            @Override
            public int read() throws IOException { throw new IOException("owner pipe closed"); }
        }, closes::incrementAndGet);
        assertEquals(4, closes.get());
    }
}
