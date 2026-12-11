package cn.lineai.core.model;

import org.junit.Test;
import static org.junit.Assert.*;

public class SurfaceFadeTest {

    private static int alpha(int color) {
        return (color >>> 24) & 0xFF;
    }

    @Test public void zeroTransparencyLeavesThePaletteUntouched() {
        ThemePalette base = ThemePalette.dark();
        assertSame(base, SurfaceFade.apply(base, 0));
    }

    @Test public void transparencyFadesPanelsButKeepsTextOpaque() {
        ThemePalette faded = SurfaceFade.apply(ThemePalette.dark(), 50);
        assertTrue("panel alpha should drop", alpha(faded.surfaceElevated) < alpha(ThemePalette.dark().surfaceElevated));
        assertEquals("#EDF0F2", ThemePalette.toHex(faded.text));
        assertEquals("text alpha must stay opaque", 255, alpha(faded.text));
        assertEquals("border alpha must stay opaque", 255, alpha(faded.border));
        assertEquals("accent alpha must stay opaque", alpha(ThemePalette.dark().accent), alpha(faded.accent));
    }

    @Test public void fullTransparencyStillLeavesAReadableFloor() {
        ThemePalette faded = SurfaceFade.apply(ThemePalette.dark(), 100);
        assertTrue("panels keep a minimum backing", alpha(faded.bg) >= 20);
        assertTrue("panels never vanish", alpha(faded.surface) >= 20);
    }

    @Test public void outOfRangeValuesAreClamped() {
        ThemePalette base = ThemePalette.light();
        assertSame(base, SurfaceFade.apply(base, -20));
        assertEquals(alpha(SurfaceFade.apply(base, 100).bg),
                alpha(SurfaceFade.apply(base, 400).bg));
    }

    @Test public void nullPaletteStaysNull() {
        assertNull(SurfaceFade.apply(null, 40));
    }
}
