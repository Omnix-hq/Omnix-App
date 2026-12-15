package app.omux.android;

import static org.junit.Assert.*;
import java.io.DataInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class EmbeddedNetworkTest {
    @Test public void bridgeReceivesBothPairingPortsAndRejectsMissingAck() throws Exception {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            var bridge = new EmbeddedNetwork.Route(server.getLocalPort(), key);
            for (int port : new int[]{50100, 50101, 50102}) {
                var peer = new FutureTask<Void>(() -> {
                    try (Socket incoming = server.accept()) {
                        incoming.setSoTimeout(2000);
                        var input = new DataInputStream(incoming.getInputStream());
                        byte[] token = new byte[32];
                        input.readFully(token);
                        assertArrayEquals(key, token);
                        assertEquals(0x64400009, input.readInt());
                        assertEquals(port, input.readUnsignedShort());
                        if (port != 50102) incoming.getOutputStream().write(1);
                    }
                    return null;
                });
                new Thread(peer).start();
                try (Socket client = new Socket()) {
                    var pairing = new Pairing("100.64.0.9", port, new byte[32], port == 50100);
                    try {
                        bridge.connect(client, pairing, 2000);
                        assertTrue(port != 50102);
                    } catch (java.io.IOException denied) {
                        assertEquals(50102, port);
                        assertEquals("Private route unavailable", denied.getMessage());
                    }
                }
                peer.get(3, TimeUnit.SECONDS);
            }
        }
    }
}
