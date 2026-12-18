package com.RobinNotBad.BiliClient.source.rule;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;
public class ProviderRowsTest {
    @Test public void missingMiddleFieldDoesNotPairLaterUrlWithWrongTitle() {
        JsonElement root=JsonParser.parseString("{\"items\":[{\"name\":\"one\",\"url\":\"1\"},{\"name\":\"two\"},{\"name\":\"three\",\"url\":\"3\"}]}");
        assertEquals(Arrays.asList("one","two","three"), JsonPathLite.parse("$.items[*].name").column(root).cells);
        assertEquals(Arrays.asList("1","","3"), JsonPathLite.parse("$.items[*].url").column(root).cells);
    }
    @Test public void actualEmptyArrayIsNotMissingSchema() {
        JsonPathLite p=JsonPathLite.parse("$.items[*].name");
        assertTrue(p.column(JsonParser.parseString("{\"items\":[]}")).emptyArray);
        assertFalse(p.column(JsonParser.parseString("{\"error\":\"rate limit\"}")).emptyArray);
    }
}
