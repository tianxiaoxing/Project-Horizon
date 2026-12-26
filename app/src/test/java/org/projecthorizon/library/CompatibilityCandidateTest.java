package org.projecthorizon.library;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class CompatibilityCandidateTest {
    private static final String VALID="A\tN\tVERIFIED\t1.0\tDevice\t2026-12-24\tQA1\trace";
    private static List<CompatibilityCatalog.Row> parse(String data) throws Exception {
        return CompatibilityCatalog.read(new StringReader(data));
    }
    @Test public void normal() { assertEquals(2.25f, PresentationCorrection.NORMAL.guestX(2.25f, 7),0f); }
    @Test public void parseDefaults() { assertSame(PresentationCorrection.NORMAL,PresentationCorrection.parse(null)); assertSame(PresentationCorrection.NORMAL,PresentationCorrection.parse("broken")); }
    @Test public void pixelsAndTouchesMatchOriginalAsymmetricCard() {
        String[] card={"A11>>","2B.34","/5.C6"};
        String[][] expected={card,{">>11A","43.B2","6C.5/"},{"/5.C6","2B.34","A11>>"},{"6C.5/","43.B2",">>11A"}};
        for(PresentationCorrection c:PresentationCorrection.values()) {
            for(int y=0;y<3;y++)for(int x=0;x<5;x++){
                int sx=(int)c.guestX(x+.5f,5), sy=(int)c.guestY(y+.5f,3);
                assertEquals(expected[c.ordinal()][y].charAt(x),card[sy].charAt(sx));
            }
            assertSame(c,PresentationCorrection.parse(c.name()));
        }
    }
    @Test public void boundariesAndResizing() { for(int n:new int[]{1,320,1080,1920}){
        float edge=PresentationCorrection.MIRROR_X.guestX(0,n); assertTrue(edge<n && edge>=0);assertEquals(0f,PresentationCorrection.MIRROR_Y.guestY(n,n),0f);
        if(n>10) assertEquals(n-10.5f,PresentationCorrection.ROTATE_180.guestX(10.5f,n),0f); } }

    @Test public void unknownSize() {assertEquals(2f,PresentationCorrection.MIRROR_X.guestX(2,0),0);}
    @Test public void actualCatalogHasNoVerifiedRetailClaim() throws Exception {
        String p=System.getProperty("horizon.fixture","src/main/assets/horizon/compatibility.tsv");
        List<CompatibilityCatalog.Row> l;
        try(Reader reader=new InputStreamReader(new FileInputStream(p),StandardCharsets.UTF_8)){l=CompatibilityCatalog.read(reader);}
        assertEquals(2,l.size());assertTrue(l.get(0).matches(" BROTATO "));assertTrue(l.get(1).matches("eden"));assertFalse(l.get(0).matches("no such game"));
        assertEquals(CompatibilityCatalog.State.ISSUE,l.get(0).status);assertEquals(CompatibilityCatalog.State.REPORTED_OK,l.get(1).status);
    }
    @Test public void verifiedNeedsVersionDeviceEvidence() throws Exception {
        assertEquals(1,parse(VALID).size());
        for(String col:new String[]{"1.0","Device","QA1"})assertThrows(IOException.class,()->parse(VALID.replace(col,"?")));
    }
    @Test public void corruptRowsCannotBecomeClaims() {
        for(String row:new String[]{"short",VALID.replace("VERIFIED","MAGIC"),VALID.replace("2026-12-24","recent"),VALID.replace("Device","")})
            assertThrows(IOException.class,()->parse(row));
    }
    @Test public void emptyCatalogIsUnknown() throws Exception {assertTrue(parse("# no entries\n").isEmpty());}
    @Test public void multilanePublicData() throws Exception {
       assertEquals(2,parse(VALID+"\n"+VALID.replace("VERIFIED","UNTESTED")).size());
    }
}
