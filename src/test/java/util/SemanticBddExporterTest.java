package util;

import bdd.BddManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import datamodel.ipv4.Prefix;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SemanticBddExporterTest {
  @Rule public TemporaryFolder temporaryFolder = new TemporaryFolder();

  @Test
  public void dumpPreservesCompletePrefixFunctionAndVariableMeanings() throws Exception {
    BddManager manager = new BddManager(10_000, 1_000);
    try {
      int root = manager.getBddPrefixWrapper().encodePrefix(Prefix.of("192.0.2.0/24"));
      Path output = temporaryFolder.newFolder().toPath();

      SemanticBddExporter.Summary summary =
          SemanticBddExporter.dump(manager, List.of(root), output);
      JsonObject manifest =
          JsonParser.parseReader(Files.newBufferedReader(output.resolve("manifest.json")))
              .getAsJsonObject();
      Map<Integer, JsonObject> nodes = readNodes(output.resolve("nodes.jsonl"));
      Map<Integer, JsonObject> variables = variables(manifest.getAsJsonArray("variables"));

      assertEquals("expresso-semantic-bdd-v1", manifest.get("format").getAsString());
      assertEquals(root, manifest.getAsJsonArray("roots").get(0).getAsInt());
      assertEquals(summary.getReachableNodeCount(), nodes.size());
      assertTrue(nodes.containsKey(root));
      assertTrue(nodes.containsKey(0));
      assertTrue(nodes.containsKey(1));
      assertEquals("prefixIp", variables.get(0).get("kind").getAsString());
      assertEquals(31, variables.get(0).get("bit").getAsInt());
      assertEquals("prefixLength", variables.get(32).get("kind").getAsString());
      assertEquals(5, variables.get(32).get("bit").getAsInt());

      for (JsonObject node : nodes.values()) {
        if (node.has("terminal")) {
          continue;
        }
        assertTrue(variables.containsKey(node.get("var").getAsInt()));
        assertTrue(nodes.containsKey(node.get("low").getAsInt()));
        assertTrue(nodes.containsKey(node.get("high").getAsInt()));
      }

      assertTrue(evaluate(root, "192.0.2.0", 24, nodes, variables));
      assertFalse(evaluate(root, "192.0.3.0", 24, nodes, variables));
      assertFalse(evaluate(root, "192.0.2.0", 25, nodes, variables));
    } finally {
      manager.clean();
    }
  }

  private static Map<Integer, JsonObject> readNodes(Path path) throws Exception {
    Map<Integer, JsonObject> nodes = new HashMap<>();
    try (BufferedReader reader = Files.newBufferedReader(path)) {
      String line;
      while ((line = reader.readLine()) != null) {
        JsonObject node = JsonParser.parseString(line).getAsJsonObject();
        nodes.put(node.get("id").getAsInt(), node);
      }
    }
    return nodes;
  }

  private static Map<Integer, JsonObject> variables(JsonArray array) {
    Map<Integer, JsonObject> variables = new HashMap<>();
    for (JsonElement element : array) {
      JsonObject variable = element.getAsJsonObject();
      variables.put(variable.get("id").getAsInt(), variable);
    }
    return variables;
  }

  private static boolean evaluate(
      int root,
      String ip,
      int prefixLength,
      Map<Integer, JsonObject> nodes,
      Map<Integer, JsonObject> variables) {
    long address = Prefix.of(ip + "/32").getIp().asLong();
    int node = root;
    while (node > 1) {
      JsonObject row = nodes.get(node);
      JsonObject variable = variables.get(row.get("var").getAsInt());
      int bit = variable.get("bit").getAsInt();
      boolean high =
          variable.get("kind").getAsString().equals("prefixIp")
              ? ((address >>> bit) & 1) == 1
              : ((prefixLength >>> bit) & 1) == 1;
      node = row.get(high ? "high" : "low").getAsInt();
    }
    return node == 1;
  }
}
