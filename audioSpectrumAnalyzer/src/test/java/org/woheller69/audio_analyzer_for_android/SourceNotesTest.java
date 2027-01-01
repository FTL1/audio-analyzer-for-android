package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SourceNotesTest {
    @Test
    public void fanCalloutListsAnAlternativeBladeCount() {
        SourceId.Result r = new SourceId.Result();
        r.label = "fan or drone";
        r.rpm = 1140;
        r.blades = 5;
        r.bpfHz = 95;
        String text = SourceNotes.callout(r, 95);
        assertTrue(text.contains("1,140") || text.contains("1140"));
        assertTrue(text.contains("6 blades"));
        assertEquals("Low", SourceNotes.confidence(0.2));
        assertTrue(SourceNotes.bodyBand(1.2));
    }
}
