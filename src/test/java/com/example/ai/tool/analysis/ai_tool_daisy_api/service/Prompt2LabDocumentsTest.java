package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The portal rows as Jan's HMA and lab files: exact values, Jan's names, groups and units, the IR Combi report
 * references, the Iodine loading as the portal shows it, and a 0 in a lab field as "not determined".
 */
class Prompt2LabDocumentsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void hmaHasJansElementsInHisOrderWithExactValues() throws Exception {
        ObjectNode doc = Prompt2LabDocuments.hma(MAPPER, row("""
                {"id": 3, "client_id": 1, "admin_id": 9, "date_of_analysis": "2026-10-01", "report_number": "R-1",
                 "hair_type": "head", "calcium": 45, "magnesium": 6, "sodium": 20, "potassium": 9, "zinc": 18,
                 "phosphorus": 15, "copper": 1.230, "iron": 2.100, "manganese": 0.035, "chromium": 0.120,
                 "nickel": 0.080, "lead": 0.000, "arsenic": 0.002, "mercury": 0.010, "cadmium": 0.001,
                 "selenium": 0.150, "molybdenum": 0.090, "aluminum": 0.400, "lithium": 0.010, "boron": 0.100,
                 "cobalt": 0.030, "professional_viewable": true}"""), "Test Client");

        assertEquals("hma_analysis_result", doc.get("document_type").asText());
        assertEquals("2026-10-01", doc.get("analysis_date").asText());
        assertEquals("R-1", doc.get("report_number").asText());
        assertEquals("head", doc.get("hair_type").asText());
        assertEquals("mg%", doc.at("/structured_data/unit").asText());
        JsonNode elements = doc.at("/structured_data/elements");
        assertEquals(List.of("Ca", "Mg", "Na", "K", "Fe", "Cu", "Mn", "Zn", "Cr", "Se", "P", "Pb", "Hg", "Cd", "As", "Al",
                "Ni", "Co", "Mo", "Li", "B"), values(elements, "symbol"));
        assertEquals("IJzer", elements.get(4).get("element").asText());
        assertEquals("giftige_metalen", elements.get(11).get("group").asText());
        assertEquals("andere_mineralen", elements.get(20).get("group").asText());
        assertEquals("45", elements.get(0).get("value").toString());
        assertEquals("1.23", elements.get(5).get("value").toString());
        assertEquals("0.035", elements.get(6).get("value").toString());
        assertEquals("0", elements.get(11).get("value").toString(), "an HMA 0 is a measurement and stays");
        assertFalse(doc.toString().contains("admin_id"), "no portal columns beyond Jan's fields");
    }

    @Test
    void irCombiGoesToJansRouteWithReportReferencesAndEmptyFieldsAsNull() throws Exception {
        ObjectNode doc = Prompt2LabDocuments.irCombi(MAPPER, row("""
                {"date_of_analysis": "2026-09-15", "crp_hs": 1.400, "ldl_ox_antistoffen": 0.000, "glucose": 5.600,
                 "insuline": 120.000, "c_peptide": 1.100, "homocysteine": 8.000, "is_diabetic": false,
                 "is_synthetic_insulin_use": true, "homa2_c_peptide": 0.000, "homa2_c_peptide_pct_b": 0.000,
                 "homa2_c_peptide_pct_s": 0.000, "homa2_c_insulin": 2.100, "homa2_c_insulin_pct_b": 150.000,
                 "homa2_c_insulin_pct_s": 47.600}"""), "Test Client");

        assertEquals("lab_analysis_result", doc.get("document_type").asText());
        assertTrue(doc.get("canonical_lab_analysis").asText().toLowerCase().contains("insuline"), "Jan's route word");
        assertEquals("blood", doc.get("lab_type").asText());
        assertEquals("2026-09-15", doc.at("/sample/collection_date").asText());
        JsonNode results = doc.at("/structured_data/results");
        assertEquals(List.of("CRP-HS", "LDL-ox antistoffen", "Glucose (nuchter)", "Insuline", "C-Peptide",
                "Homocysteine (Plasma)"), values(results, "test"));
        assertTrue(results.get(1).get("value").isNull(), "0 is the portal's empty field");
        assertEquals("5.6", results.get(2).get("value").toString());
        assertEquals("mmol/l", results.get(2).get("unit").asText());
        assertEquals("4.5 - 6.5", results.get(2).get("reference_range").asText());
        assertEquals("nee", doc.at("/structured_data/source_labels/diabetes").asText());
        assertEquals("ja", doc.at("/structured_data/source_labels/gebruik synthetische insuline").asText());
        assertEquals(List.of("HOMA2 (insuline): IR 2.1; %B 150; %S 47.6"), texts(doc.at("/structured_data/source_calculated")),
                "only the HOMA2 calculation the portal has");
    }

    @Test
    void irCombiWithoutHomaHasNoCalculatedValues() throws Exception {
        ObjectNode doc = Prompt2LabDocuments.irCombi(MAPPER, row("{\"date_of_analysis\": \"2026-09-15\", \"glucose\": 5.0}"), "C");
        assertTrue(doc.at("/structured_data/source_calculated").isMissingNode());
        assertEquals("onbekend", doc.at("/structured_data/source_labels/diabetes").asText());
    }

    @Test
    void iodineHasTheLoadingAsThePortalShowsItAndNoReferences() throws Exception {
        ObjectNode doc = Prompt2LabDocuments.iodine(MAPPER, row("""
                {"date_of_analysis": "2026-08-01", "report_number": "", "iodide_spot_value": 0.210,
                 "iodide_24h_excretion": 23.150, "bromide_spot_value": 4.000, "bromide_24h_excretion": 6.500,
                 "chloride_spot_value": 0.000, "chloride_24h_excretion": 0.000, "fluoride_spot_value": 0.000,
                 "fluoride_24h_excretion": 0.000}"""), "C");

        assertTrue(doc.get("canonical_lab_analysis").asText().toLowerCase().contains("jodium"), "Jan's route word");
        assertEquals("urine", doc.get("lab_type").asText());
        JsonNode results = doc.at("/structured_data/results");
        assertEquals(9, results.size());
        assertEquals("Iodide 24 uur test (loading)", results.get(0).get("test").asText());
        assertEquals("46.3", results.get(0).get("value").toString(), "100 × 23.15 / 50");
        assertEquals("%", results.get(0).get("unit").asText());
        assertEquals("23.15", results.get(1).get("value").toString());
        assertEquals("mg/L", results.get(5).get("unit").asText());
        assertTrue(results.get(3).get("value").isNull(), "chloride 0 = not determined");
        assertTrue(results.get(7).get("value").isNull(), "fluoride 0 = not determined");
        for (JsonNode r : results) {
            assertFalse(r.has("reference_range"));
        }

        ObjectNode noExcretion = Prompt2LabDocuments.iodine(MAPPER, row("{\"iodide_24h_excretion\": 0}"), "C");
        assertTrue(noExcretion.at("/structured_data/results/0/value").isNull());
    }

    @Test
    void hrvReportNamesTheMeasurementAndItsPdfs() throws Exception {
        ObjectNode doc = Prompt2LabDocuments.hrvReport(MAPPER, row("{\"id\": 4, \"date_of_analysis\": \"2026-11-01\", "
                + "\"report_number\": \"H-1\", \"data\": {\"1\": {}}}"), List.of("attachment"), "C");
        assertEquals("hrv_report_pdf", doc.get("document_type").asText());
        assertEquals("2026-11-01", doc.get("analysis_date").asText());
        assertEquals(List.of("attachment"), texts(doc.get("pdf_attachments")));
        assertFalse(doc.has("data"), "the typed day values are not used (Jan: the PDF)");
    }

    private static JsonNode row(String json) throws Exception {
        return MAPPER.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(json);
    }

    private static List<String> values(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(item -> out.add(item.get(field).asText()));
        return out;
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(item -> out.add(item.asText()));
        return out;
    }
}
