package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SessionBundleTest {
    @Test
    public void bundleChecksumAndRoundTripCrypto() throws Exception {
        File dir = new File("build/bundle-test");
        dir.mkdirs();
        File zip = new File(dir, "one.ihb");
        String manifest = SessionBundle.manifest("b1", "s1", "phoneA", "mic,baro", 100, 50, "pending");
        SessionBundle.writeZip(zip, manifest, "gps_ns,mic\n1,0.1\n", "svid\n", "lat\n", "chirp\n", "family\n");
        String sha = SessionBundle.sha256File(zip);
        assertEquals(64, sha.length());
        byte[] key = BundleCrypto.fromHex("00112233445566778899aabbccddeeff");
        byte[] plain = SessionBundle.readAll(zip);
        byte[] enc = BundleCrypto.encrypt(key, plain);
        byte[] dec = BundleCrypto.decrypt(key, enc);
        assertArrayEquals(plain, dec);
        assertTrue(manifest.contains("infraharmonic-session-bundle"));
        System.out.println("bundle sha256 " + sha + " bytes " + plain.length);
    }
}
