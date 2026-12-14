package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2HmaAnchors.LayerDirection;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Jan's HMA anchor rules (p2_hma_anchors.py, doc 14 Bijlage C) on made-up values. */
class Prompt2HmaAnchorsTest {

    private static Map<String, Double> values(Object... symbolsAndValues) {
        Map<String, Double> v = new HashMap<>();
        for (int i = 0; i < symbolsAndValues.length; i += 2) {
            v.put((String) symbolsAndValues[i], ((Number) symbolsAndValues[i + 1]).doubleValue());
        }
        return v;
    }

    private static List<String> ids(Map<String, Double> v) {
        return Prompt2HmaAnchors.anchors(v, TEXTS).stream().map(a -> a.id()).toList();
    }

    @Test
    void aSlowTempoWithLowSodiumAndPotassiumIsGeremdInMacroAndRatio() {
        Map<String, Double> v = values("Ca", 80, "Mg", 8, "Na", 3, "K", 2, "Pb", 0.1);

        assertEquals(List.of("M6", "M7", "R1", "R6", "B_Na/K", "B_Ca/Mg", "B_Ca/K", "B_Na/Mg", "C2", "U3"), ids(v));
        Map<String, LayerDirection> layers = Prompt2HmaAnchors.layerDirections(Prompt2HmaAnchors.anchors(v, TEXTS), TEXTS);
        assertEquals(new LayerDirection("GEREMD", TEXTS.line(HMA_LAYER_DECIDED, "2", "GEREMD", "0")), layers.get("macro"));
        assertEquals(new LayerDirection("GEREMD", TEXTS.line(HMA_LAYER_DECIDED, "6", "GEREMD", "0")), layers.get("ratio"));
        assertEquals(new LayerDirection("no_direction", TEXTS.line(HMA_LAYER_NO_ANCHOR)), layers.get("micro"));
        assertEquals(TEXTS.anchorDescription("R1", "matig"),
                Prompt2HmaAnchors.anchors(v, TEXTS).get(2).description());
        assertEquals(TEXTS.line(HMA_ABOVE_RANGE, "Ca/Mg", "4", "9.5"), Prompt2HmaAnchors.anchors(v, TEXTS).get(5).description());
        assertEquals(List.of("Pb"), Prompt2HmaAnchors.anchors(v, TEXTS).get(9).markers());
    }

    @Test
    void aFastTempoGivesOverdriveRatiosAndASingleMacroAnchorDecidesNothing() {
        Map<String, Double> v = values("Ca", 10, "Mg", 5, "Na", 50, "K", 10);

        assertEquals(List.of("M3", "R2", "B_Ca/Mg", "B_Ca/K", "B_Na/Mg"), ids(v));
        assertEquals(TEXTS.anchorDescription("R2", "matig"), Prompt2HmaAnchors.anchors(v, TEXTS).get(1).description());
        Map<String, LayerDirection> layers = Prompt2HmaAnchors.layerDirections(Prompt2HmaAnchors.anchors(v, TEXTS), TEXTS);
        assertEquals(new LayerDirection("no_direction",
                TEXTS.line(HMA_LAYER_ONE_ANCHOR, "OVERDRIVE")), layers.get("macro"));
        assertEquals(new LayerDirection("OVERDRIVE", TEXTS.line(HMA_LAYER_DECIDED, "4", "OVERDRIVE", "0")), layers.get("ratio"));
    }

    @Test
    void aLayerWithoutADominantDirectionNamesItsCountsInOrderOfAppearance() {
        Map<String, Double> v = values("Ca", 10, "Mg", 5, "Na", 30, "K", 3);

        assertEquals(new LayerDirection("no_direction",
                        TEXTS.line(HMA_LAYER_CONFLICT, "'OVERDRIVE': 1, 'GEREMD': 1, 'LABIEL': 2")),
                Prompt2HmaAnchors.layerDirections(Prompt2HmaAnchors.anchors(v, TEXTS), TEXTS).get("macro"));
    }

    @Test
    void fourHighMacroMineralsCountAgainstTheLead() {
        Map<String, Double> v = values("Ca", 200, "Mg", 25, "Na", 120, "K", 15, "Fe", 5, "Cu", 3);

        assertEquals(List.of("M1", "M2", "M5", "M9", "M13", "M15"),
                ids(v).stream().filter(id -> id.startsWith("M")).toList());
        assertEquals(new LayerDirection("GEREMD", TEXTS.line(HMA_LAYER_DECIDED, "4", "GEREMD", "2")),
                Prompt2HmaAnchors.layerDirections(Prompt2HmaAnchors.anchors(v, TEXTS), TEXTS).get("macro"));
        assertEquals(new LayerDirection("OVERDRIVE", TEXTS.line(HMA_LAYER_DECIDED, "2", "OVERDRIVE", "0")),
                Prompt2HmaAnchors.layerDirections(Prompt2HmaAnchors.anchors(v, TEXTS), TEXTS).get("micro"));
    }

    @Test
    void theTempoDegreeFollowsCaK() {
        assertEquals(new Prompt2HmaAnchors.Tempo("laag", "licht"), Prompt2HmaAnchors.tempo(values("Ca", 50, "K", 10, "Na", 4, "Mg", 2)));
        assertEquals(new Prompt2HmaAnchors.Tempo("laag", "duidelijk"), Prompt2HmaAnchors.tempo(values("Ca", 50, "K", 1, "Na", 4, "Mg", 2)));
        assertEquals(new Prompt2HmaAnchors.Tempo("hoog", "duidelijk"), Prompt2HmaAnchors.tempo(values("Ca", 3, "K", 10, "Na", 50, "Mg", 2)));
        assertEquals(new Prompt2HmaAnchors.Tempo("wisselend", null), Prompt2HmaAnchors.tempo(values("Ca", 50, "K", 1, "Na", 50, "Mg", 2)));
        assertEquals(new Prompt2HmaAnchors.Tempo(null, null), Prompt2HmaAnchors.tempo(values("Ca", 50, "K", 0, "Na", 50, "Mg", 2)));
    }

    @Test
    void theBufferFollowsPotassiumPhosphorusAndZinc() {
        assertEquals("C", Prompt2HmaAnchors.bufferStatus(Set.of("K", "Zn")));
        assertEquals("B", Prompt2HmaAnchors.bufferStatus(Set.of("K")));
        assertEquals("B", Prompt2HmaAnchors.bufferStatus(Set.of("P", "Na")));
        assertEquals("A", Prompt2HmaAnchors.bufferStatus(Set.of("Na")));
    }
}
