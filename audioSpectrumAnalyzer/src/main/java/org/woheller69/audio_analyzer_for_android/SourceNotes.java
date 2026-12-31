package org.woheller69.audio_analyzer_for_android;

import java.util.Locale;

/** Plain-language source callouts. Alternatives stay listed when the spectrum cannot decide. */
public final class SourceNotes {
    private SourceNotes() {}

    public static String confidence(double c) {
        if (c >= 0.75) return "High";
        if (c >= 0.45) return "Med";
        return "Low";
    }

    public static String callout(SourceId.Result r, double hz) {
        if (r == null) return "Likely source: not identified";
        if ("fan or drone".equals(r.label) && r.rpm > 0) {
            String alt = "";
            if (r.blades > 0) {
                alt = String.format(Locale.US, " Also possible: about %.0f RPM with %d blades, or a drone.",
                        60.0 * hz / Math.max(1, r.blades == 5 ? 6 : 5), r.blades == 5 ? 6 : 5);
            }
            return String.format(Locale.US, "Likely fan: about %.0f RPM, %d blades, blade pass %.0f Hz.%s",
                    r.rpm, r.blades, r.bpfHz > 0 ? r.bpfHz : hz, alt);
        }
        if (r.label != null && r.label.contains("transformer")) {
            return "Transformer, grid-locked. Pumps drift instead.";
        }
        if (r.label != null && r.label.contains("pump")) {
            return String.format(Locale.US, "Pump or motor, shaft %.1f Hz. Slip can move this line.", r.shaftHz);
        }
        if (hz > 0 && hz < 20) return "Infrasound tone, type not identified";
        return "Likely source: " + (r.label == null ? "not identified" : r.label);
    }

    public static String harmonics(double hz) {
        if (!(hz > 0)) return "";
        return String.format(Locale.US, "x2 %.0f Hz   x3 %.0f Hz   x4 %.0f Hz", hz * 2, hz * 3, hz * 4);
    }

    public static boolean bodyBand(double hz) {
        return (hz >= 0.2 && hz <= 0.5) || (hz >= 1.0 && hz <= 2.0) || (hz >= 8.0 && hz <= 12.0);
    }
}
