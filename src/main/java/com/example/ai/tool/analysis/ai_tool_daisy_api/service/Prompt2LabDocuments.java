package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * The portal's typed analyses as Jan's Prompt 2 files (p2 v0.47): the hair mineral analysis for A4b
 * ({@code hma_analysis_result}) and IR Combi and Iodine as laboratory reports for A4d ({@code lab_analysis_result},
 * named so that his route finds doc 23 §5.4 and §5.8). Values exactly as stored; the bands, ratios and
 * classifications are later steps' work. The portal keeps no units or reference values: units are those of the lab
 * reports; IR Combi gets the reference values of the IR Combi Plus report (doc 23 §5.4.4 classifies only against
 * report references), Iodine has none in its source. A lab value of 0 is the portal's empty field (IR Combi defaults
 * to 0, Iodine fields are required) and stays null, as "not determined" in Jan's files.
 */
final class Prompt2LabDocuments {

    static final String HMA_RESULT = "hma_analysis_result";
    static final String LAB_RESULT = "lab_analysis_result";
    static final String HRV_REPORT = "hrv_report_pdf";
    static final String IR_COMBI = "Insuline Resistentie Combi analyse (bloed)";
    static final String IODINE = "24 uurs Jodium / Bromide analyse (urine)";
    static final String IODINE_LOADING = "Iodide 24 uur test (loading)";

    /** A portal column and how Jan's file names it. */
    record Element(String column, String element, String symbol, String group) {
    }

    record LabTest(String column, String test, String unit, String referenceRange) {
    }

    /** Jan's HMA order and Dutch names (doc 14 Bijlage B), with boron, which the portal also stores. */
    static final List<Element> HMA_ELEMENTS = List.of(
            new Element("calcium", "Calcium", "Ca", "voedingsmineralen"),
            new Element("magnesium", "Magnesium", "Mg", "voedingsmineralen"),
            new Element("sodium", "Natrium", "Na", "voedingsmineralen"),
            new Element("potassium", "Kalium", "K", "voedingsmineralen"),
            new Element("iron", "IJzer", "Fe", "voedingsmineralen"),
            new Element("copper", "Koper", "Cu", "voedingsmineralen"),
            new Element("manganese", "Mangaan", "Mn", "voedingsmineralen"),
            new Element("zinc", "Zink", "Zn", "voedingsmineralen"),
            new Element("chromium", "Chroom", "Cr", "voedingsmineralen"),
            new Element("selenium", "Selenium", "Se", "voedingsmineralen"),
            new Element("phosphorus", "Fosfor", "P", "voedingsmineralen"),
            new Element("lead", "Lood", "Pb", "giftige_metalen"),
            new Element("mercury", "Kwik", "Hg", "giftige_metalen"),
            new Element("cadmium", "Cadmium", "Cd", "giftige_metalen"),
            new Element("arsenic", "Arseen", "As", "giftige_metalen"),
            new Element("aluminum", "Aluminium", "Al", "giftige_metalen"),
            new Element("nickel", "Nikkel", "Ni", "andere_mineralen"),
            new Element("cobalt", "Kobalt", "Co", "andere_mineralen"),
            new Element("molybdenum", "Molybdeen", "Mo", "andere_mineralen"),
            new Element("lithium", "Lithium", "Li", "andere_mineralen"),
            new Element("boron", "Borium", "B", "andere_mineralen"));

    /** The six IR Combi values the portal stores, with the units and reference values of the IR Combi Plus report. */
    static final List<LabTest> IR_COMBI_TESTS = List.of(
            new LabTest("crp_hs", "CRP-HS", "mg/l", "0.00 - 1.00"),
            new LabTest("ldl_ox_antistoffen", "LDL-ox antistoffen", "mIU/ml", "<= 800"),
            new LabTest("glucose", "Glucose (nuchter)", "mmol/l", "4.5 - 6.5"),
            new LabTest("insuline", "Insuline", "pmol/l", "18 - 173"),
            new LabTest("c_peptide", "C-Peptide", "nmol/l", "0.37 - 1.47"),
            new LabTest("homocysteine", "Homocysteine (Plasma)", "µmol/l", "< 6.3"));

    /** The Iodine values after the loading percentage, in Jan's order. */
    static final List<LabTest> IODINE_TESTS = List.of(
            new LabTest("iodide_24h_excretion", "Iodide 24 uur uitscheiding", "mg", null),
            new LabTest("bromide_24h_excretion", "Bromide 24 uur uitscheiding", "mg", null),
            new LabTest("fluoride_24h_excretion", "Fluoride 24 uur uitscheiding", "mg", null),
            new LabTest("chloride_24h_excretion", "Chloride 24 uur uitscheiding", "mg", null),
            new LabTest("iodide_spot_value", "Iodide spot test", "mg/L", null),
            new LabTest("bromide_spot_value", "Bromide spot test", "mg/L", null),
            new LabTest("fluoride_spot_value", "Fluoride spot test", "mg/L", null),
            new LabTest("chloride_spot_value", "Chloride spot test", "mg/L", null));

    /** The iodine dose of the loading test: the portal shows 100 × 24-hour excretion / 50 mg as the percentage. */
    private static final BigDecimal LOADING_DOSE_MG = new BigDecimal("50");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private Prompt2LabDocuments() {
    }

    /** Jan's HMA file from a {@code hair_and_mineral_analyses} row. */
    static ObjectNode hma(ObjectMapper mapper, JsonNode row, String clientName) {
        ObjectNode doc = Prompt2ClientInput.header(mapper, HMA_RESULT, "platform: haar- en mineraalanalyse", clientName);
        doc.put("report_number", row.path("report_number").asText(""));
        doc.put("analysis_date", row.path("date_of_analysis").asText(""));
        doc.put("hair_type", row.path("hair_type").asText(""));
        ObjectNode data = doc.putObject("structured_data");
        data.put("unit", "mg%");
        ArrayNode elements = data.putArray("elements");
        for (Element e : HMA_ELEMENTS) {
            ObjectNode element = elements.addObject();
            element.put("element", e.element());
            element.put("symbol", e.symbol());
            element.put("group", e.group());
            element.put("value", number(row.get(e.column())));
        }
        notes(doc, "Waarden zoals het platform ze heeft opgeslagen (mg%).",
                "Referentiebanden, ideaalwaarden en verhoudingen worden niet in de invoer gezet; die berekent de backend uit doc 14 Bijlage B.");
        return doc;
    }

    /** Jan's lab file of the IR Combi from an {@code ir_combis} row. */
    static ObjectNode irCombi(ObjectMapper mapper, JsonNode row, String clientName) {
        ObjectNode doc = lab(mapper, IR_COMBI, "blood", row, clientName);
        ObjectNode data = doc.putObject("structured_data");
        ArrayNode results = data.putArray("results");
        for (LabTest t : IR_COMBI_TESTS) {
            result(results, t, labValue(row.get(t.column())));
        }
        ObjectNode labels = data.putObject("source_labels");
        labels.put("diabetes", yesNo(row.get("is_diabetic")));
        labels.put("gebruik synthetische insuline", yesNo(row.get("is_synthetic_insulin_use")));
        ArrayNode calculated = data.putArray("source_calculated");
        homa(calculated, "C-peptide", row, "homa2_c_peptide");
        homa(calculated, "insuline", row, "homa2_c_insulin");
        if (calculated.isEmpty()) {
            data.remove("source_calculated");
        }
        notes(doc, "Waarden zoals het platform ze heeft opgeslagen; een 0 (leeg veld) staat als null.",
                "Het platform slaat alleen deze zes waarden op, zonder eenheden en referentiewaarden; die zijn van het IR Combi Plus-rapport.");
        return doc;
    }

    /** Jan's lab file of the Iodine test from an {@code iodine_test_data} row. */
    static ObjectNode iodine(ObjectMapper mapper, JsonNode row, String clientName) {
        ObjectNode doc = lab(mapper, IODINE, "urine", row, clientName);
        ArrayNode results = doc.putObject("structured_data").putArray("results");
        BigDecimal excretion = labValue(row.get("iodide_24h_excretion"));
        result(results, new LabTest(null, IODINE_LOADING, "%", null), excretion == null ? null
                : strip(excretion.multiply(HUNDRED).divide(LOADING_DOSE_MG, 2, RoundingMode.HALF_UP)));
        for (LabTest t : IODINE_TESTS) {
            result(results, t, labValue(row.get(t.column())));
        }
        notes(doc, "Waarden zoals het platform ze heeft opgeslagen; een 0 (verplicht veld, niet bepaald) staat als null.",
                "De loading is berekend zoals het platform hem toont: 100 × jodide-uitscheiding 24 uur / 50 mg.",
                "Geen referentiewaarden in de bron.");
        return doc;
    }

    /**
     * The HRV measurement the client has: date, report number and the names of its PDF attachments. Its values are
     * read from the PDF (Jan: the report, not the typed values).
     */
    static ObjectNode hrvReport(ObjectMapper mapper, JsonNode row, List<String> attachments, String clientName) {
        ObjectNode doc = Prompt2ClientInput.header(mapper, HRV_REPORT, "platform: hartritmevariabiliteit", clientName);
        doc.put("analysis_date", row.path("date_of_analysis").asText(""));
        doc.put("report_number", row.path("report_number").asText(""));
        ArrayNode pdfs = doc.putArray("pdf_attachments");
        attachments.forEach(name -> pdfs.add(name));
        notes(doc, "De waarden komen uit het HRV-rapport (pdf); dat wordt apart gelezen.");
        return doc;
    }

    private static ObjectNode lab(ObjectMapper mapper, String analysis, String labType, JsonNode row, String clientName) {
        ObjectNode doc = Prompt2ClientInput.header(mapper, LAB_RESULT, "platform: " + analysis, clientName);
        doc.put("canonical_lab_analysis", analysis);
        doc.put("lab_type", labType);
        doc.putObject("sample").put("collection_date", row.path("date_of_analysis").asText(""));
        return doc;
    }

    private static void result(ArrayNode results, LabTest test, BigDecimal value) {
        ObjectNode r = results.addObject();
        r.put("test", test.test());
        r.put("value", value);
        r.put("unit", test.unit());
        if (test.referenceRange() != null) {
            r.put("reference_range", test.referenceRange());
        }
    }

    /** "HOMA2 (C-peptide): IR 1.2; %B 145; %S 81" when the portal has the calculation (not all three 0). */
    private static void homa(ArrayNode calculated, String basis, JsonNode row, String column) {
        BigDecimal ir = labValue(row.get(column));
        BigDecimal b = labValue(row.get(column + "_pct_b"));
        BigDecimal s = labValue(row.get(column + "_pct_s"));
        if (ir == null && b == null && s == null) {
            return;
        }
        List<String> parts = new ArrayList<>();
        parts.add("IR " + plain(ir));
        parts.add("%B " + plain(b));
        parts.add("%S " + plain(s));
        calculated.add("HOMA2 (" + basis + "): " + String.join("; ", parts));
    }

    private static String plain(BigDecimal value) {
        return value == null ? "niet berekend" : value.toPlainString();
    }

    private static String yesNo(JsonNode value) {
        return value == null || value.isNull() ? "onbekend" : value.asBoolean() ? "ja" : "nee";
    }

    private static void notes(ObjectNode doc, String... notes) {
        ArrayNode list = doc.putArray("conversion_notes");
        for (String note : notes) {
            list.add(note);
        }
    }

    /** A stored number exactly (no trailing zeros); null when there is none. */
    static BigDecimal number(JsonNode value) {
        if (value == null || value.isNull() || !value.isNumber()) {
            return null;
        }
        return strip(value.decimalValue());
    }

    /** A lab value: as {@link #number}, but 0 (the portal's empty field) is null. */
    static BigDecimal labValue(JsonNode value) {
        BigDecimal number = number(value);
        return number == null || number.signum() == 0 ? null : number;
    }

    /** 45.000 → 45, 0.0350 → 0.035, 100 stays 100 (not 1E+2). */
    private static BigDecimal strip(BigDecimal value) {
        return new BigDecimal(value.stripTrailingZeros().toPlainString());
    }
}
