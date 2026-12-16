package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Python's json.dumps, str, repr and splitlines, as Jan's scripts print them. */
class Prompt2PyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void dumpsWritesAsPythonWithoutAsciiEscapes() throws IOException {
        JsonNode value = MAPPER.readTree("{\"a\": [1, 2.5, 3.0, \"é\\n\\u0001\\\"\"], \"b\": null, \"c\": true, \"d\": {}}");

        assertEquals("{\"a\": [1, 2.5, 3.0, \"é\\n\\u0001\\\"\"], \"b\": null, \"c\": true, \"d\": {}}", Prompt2Py.dumps(value));
        assertEquals("{\n \"a\": [\n  1,\n  2.5,\n  3.0,\n  \"é\\n\\u0001\\\"\"\n ],\n \"b\": null,\n \"c\": true,\n \"d\": {}\n}",
                Prompt2Py.dumpsIndent1(value));
    }

    @Test
    void floatsAreWrittenAsPythonsRepr() {
        assertEquals("1e-05", Prompt2Py.floatRepr(0.00001));
        assertEquals("0.0001", Prompt2Py.floatRepr(0.0001));
        assertEquals("1e+16", Prompt2Py.floatRepr(1e16));
        assertEquals("1234567890123456.0", Prompt2Py.floatRepr(1234567890123456.0));
        assertEquals("-2.5", Prompt2Py.floatRepr(-2.5));
        assertEquals("0.1", Prompt2Py.floatRepr(0.1));
    }

    @Test
    void formatGAndRoundAreAsPythons() {
        assertEquals("2", Prompt2Py.formatG(2.0));
        assertEquals("9.5", Prompt2Py.formatG(9.5));
        assertEquals("0.08", Prompt2Py.formatG(0.08));
        assertEquals("0.0001", Prompt2Py.formatG(0.0001));
        assertEquals("1e-05", Prompt2Py.formatG(0.00001));
        assertEquals("100000", Prompt2Py.formatG(100000));
        assertEquals("123457", Prompt2Py.formatG(123456.7));
        assertEquals("1.23457e+06", Prompt2Py.formatG(1234567));
        assertEquals("-0.5", Prompt2Py.formatG(-0.5));
        assertEquals(2.67, Prompt2Py.round(2.675, 2));
        assertEquals(0.12, Prompt2Py.round(0.125, 2));
        assertEquals(0.38, Prompt2Py.round(0.375, 2));
        assertEquals(5.7, Prompt2Py.round(5.7, 1));
    }

    @Test
    void reprChoosesItsQuotesAsPythonDoes() throws IOException {
        assertEquals("'abc'", Prompt2Py.repr("abc"));
        assertEquals("\"it's\"", Prompt2Py.repr("it's"));
        assertEquals("'a\"b'", Prompt2Py.repr("a\"b"));
        assertEquals("'a\\'b\"c'", Prompt2Py.repr("a'b\"c"));
        assertEquals("'tab\\there\\n'", Prompt2Py.repr("tab\there\n"));
        assertEquals("['a', 'b']", Prompt2Py.repr(List.of("a", "b")));
        assertEquals("None", Prompt2Py.repr(MAPPER.readTree("null")));
        assertEquals("[1, True, {'x': 'é'}]", Prompt2Py.repr(MAPPER.readTree("[1, true, {\"x\": \"é\"}]")));
        assertEquals("3", Prompt2Py.str(MAPPER.readTree("3")));
        assertEquals("tekst", Prompt2Py.str(MAPPER.readTree("\"tekst\"")));
    }

    @Test
    void splitLinesBreaksWherePythonDoes() {
        assertEquals(List.of("a", "b", "c", "d", ""), Prompt2Py.splitLines("a\r\nb\u000bc d\n\n"));
        assertEquals(List.of(), Prompt2Py.splitLines(""));
    }
}
