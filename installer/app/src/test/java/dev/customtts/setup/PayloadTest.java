package dev.customtts.setup;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Properties;
import org.junit.Test;
import static dev.customtts.setup.Payload.State.*;
import static org.junit.Assert.*;

public class PayloadTest {
    private static Payload sample() {
        Properties p = new Properties();
        p.setProperty("maps.code", "11");
        p.setProperty("maps.signer", "our signer");
        p.setProperty("maps.bytes", "3");
        p.setProperty("maps.sha256", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        p.setProperty("maps.installedAlternatives", Payload.hex(Payload.digest().digest("ab".getBytes())));
        return new Payload(p, "maps");
    }

    @Test public void verificationChecksExactContentAndLength() throws Exception {
        Payload p = sample();
        var out = new ByteArrayOutputStream();
        var events = new ArrayList<Integer>();
        assertTrue(p.transfer(new ByteArrayInputStream("abc".getBytes()), out, events::add));
        assertArrayEquals("abc".getBytes(), out.toByteArray());
        assertEquals(Integer.valueOf(100), events.get(events.size() - 1));
        for (String invalid : new String[]{"", "ab", "abb", "abcd"}) {
            assertFalse(p.transfer(new ByteArrayInputStream(invalid.getBytes()), null, null));
        }
    }

    @Test public void installedVariantsNeverQualifyForInstallation() throws Exception {
        Payload p = sample();
        assertTrue(p.matchesInstalled(new ByteArrayInputStream("ab".getBytes())));
        assertFalse(p.transfer(new ByteArrayInputStream("ab".getBytes()), new ByteArrayOutputStream(), null));
        assertFalse(p.matchesInstalled(new ByteArrayInputStream("ac".getBytes())));
    }

    @Test public void distinguishesPatchesWithTheSameVersion() {
        Payload p = sample();
        assertEquals(DIFFERENT_BUILD, p.classify(true, p.signer, 11, false));
        assertEquals(READY, p.classify(true, p.signer, 11, true));
        assertEquals(NEWER, p.classify(true, p.signer, 12, false));
        assertEquals(UPDATE, p.classify(true, p.signer, 10, false));
        assertEquals(DISABLED, p.classify(false, p.signer, 11, true));
        assertEquals(OTHER_SIGNER, p.classify(true, "different", 10, false));
    }

    @Test public void servicesComeFirstAndCompletedStepsAreSkipped() {
        assertEquals(0, Payload.next(MISSING, MISSING));
        assertEquals(0, Payload.next(UPDATE, READY));
        assertEquals(1, Payload.next(READY, MISSING));
        assertEquals(1, Payload.next(NEWER, UPDATE));
        assertEquals(-1, Payload.next(READY, READY));
        assertEquals(-1, Payload.next(READY, NEWER));
    }

    @Test public void conflictsBlockBothInstalls() {
        for (Payload.State conflict : new Payload.State[]{OTHER_SIGNER, DIFFERENT_BUILD, DISABLED, UNKNOWN}) {
            assertEquals(-1, Payload.next(conflict, MISSING));
            assertEquals(-1, Payload.next(MISSING, conflict));
        }
    }
}
