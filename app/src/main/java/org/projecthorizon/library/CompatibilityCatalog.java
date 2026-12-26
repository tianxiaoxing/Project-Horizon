package org.projecthorizon.library;

import java.io.*;
import java.util.*;

public final class CompatibilityCatalog {
    public enum State { VERIFIED, REPORTED_OK, ISSUE, UNTESTED }
    public static final class Row {
        public final String game, environment, version, device, recorded, source, note;
        public final State status;
        private Row(String[] p) {
            game = p[0]; environment = p[1]; status = State.valueOf(p[2]); version = p[3];
            device = p[4]; recorded = p[5]; source = p[6]; note = p[7];
            if (!recorded.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException("date");
            if (status == State.VERIFIED && (version.equals("?") || device.equals("?") || source.equals("?")))
                throw new IllegalArgumentException("verified without version, device or evidence");
        }
        public boolean matches(String q) {
            return (game + " " + environment).toLowerCase(Locale.ROOT).contains(q.trim().toLowerCase(Locale.ROOT));
        }
    }
    public static List<Row> read(Reader input) throws IOException {
        List<Row> out = new ArrayList<>(); BufferedReader lines = new BufferedReader(input); String line;
        while ((line = lines.readLine()) != null) {
            if (line.trim().isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("\\t", -1);
            if (p.length != 8) throw new IOException("expected 8 columns");
            for (String value : p) if (value.trim().isEmpty()) throw new IOException("empty field");
            try { out.add(new Row(p)); } catch (IllegalArgumentException e) { throw new IOException("bad compatibility evidence", e); }
        }
        return Collections.unmodifiableList(out);
    }
    private CompatibilityCatalog() {}
}
