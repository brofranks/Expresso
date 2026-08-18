package util;

import bdd.BddManager;
import bdd.BddVariableDescriptor;
import com.google.gson.stream.JsonWriter;
import controlplane.network.Router;
import controlplane.network.VirtualRouter;
import controlplane.process.bgp.ISP;
import controlplane.rib.Rib;
import controlplane.route.BgpRoute;
import datamodel.path.PathHop;
import jdd.bdd.BDD;
import main.Controller;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Writes final BGP routes and their complete reachable prefix/environment BDD graph. */
public final class SemanticBddExporter {
  private static final String FORMAT = "expresso-semantic-bdd-v1";

  private SemanticBddExporter() {}

  public static Summary dump(boolean includeIsps) throws IOException {
    Path output = Controller.storage.output._outputBase.resolve("semantic-bdd");
    Files.createDirectories(output);

    List<RouteEntry> routes = collectRoutes(includeIsps);
    Set<Integer> roots = new TreeSet<>();
    routes.forEach(route -> roots.add(route.route.getPrefixesBdd()));
    BitSet reachable = reachableNodes(Controller.bddManager.getBDD(), roots);

    validateVariables(Controller.bddManager, reachable);
    writeRoutes(output.resolve("routes.json"), routes);
    writeNodes(output.resolve("nodes.jsonl"), Controller.bddManager.getBDD(), reachable);
    writeManifest(
        output.resolve("manifest.json"),
        includeIsps,
        routes.size(),
        roots,
        reachable,
        Controller.bddManager.getVariableDescriptors());
    return new Summary(routes.size(), roots.size(), reachable.cardinality());
  }

  static Summary dump(BddManager manager, Collection<Integer> roots, Path output)
      throws IOException {
    Files.createDirectories(output);
    Set<Integer> uniqueRoots = new TreeSet<>(roots);
    BitSet reachable = reachableNodes(manager.getBDD(), uniqueRoots);

    validateVariables(manager, reachable);
    writeNodes(output.resolve("nodes.jsonl"), manager.getBDD(), reachable);
    writeManifest(
        output.resolve("manifest.json"),
        false,
        roots.size(),
        uniqueRoots,
        reachable,
        manager.getVariableDescriptors());
    return new Summary(roots.size(), uniqueRoots.size(), reachable.cardinality());
  }

  private static List<RouteEntry> collectRoutes(boolean includeIsps) {
    List<RouteEntry> routes = new ArrayList<>();
    List<String> routerNames = new ArrayList<>(Controller.cpExecutor.l3Topology.getNodes().keySet());
    Collections.sort(routerNames);
    for (String routerName : routerNames) {
      Router router = Controller.cpExecutor.l3Topology.getNodes().get(routerName);
      List<String> vrfNames = new ArrayList<>(router.getVirtualRouters().keySet());
      Collections.sort(vrfNames);
      for (String vrfName : vrfNames) {
        VirtualRouter vrf = router.getVirtualRouters().get(vrfName);
        if (vrf.getBgpProcess() != null) {
          addRoutes(routes, "router", routerName, vrfName, null, vrf.getBgpProcess().getRib());
        }
      }
    }

    if (includeIsps) {
      List<ISP> isps = new ArrayList<>(Controller.cpExecutor.bgpTopology.getISPs());
      isps.sort((left, right) -> left.getName().compareTo(right.getName()));
      for (ISP isp : isps) {
        addRoutes(routes, "isp", isp.getName(), null, isp.getName(), isp.getRib());
      }
    }
    return routes;
  }

  private static void addRoutes(
      List<RouteEntry> routes,
      String ownerType,
      String ownerName,
      String ownerVrf,
      String ownerIsp,
      Rib<BgpRoute> rib) {
    for (BgpRoute route : rib.getAllRoutes()) {
      routes.add(new RouteEntry(ownerType, ownerName, ownerVrf, ownerIsp, route));
    }
  }

  private static BitSet reachableNodes(BDD bdd, Collection<Integer> roots) {
    BitSet seen = new BitSet();
    seen.set(BddManager.BDDFalse);
    seen.set(BddManager.BDDTrue);
    int[] pending = new int[Math.max(roots.size(), 16)];
    int size = 0;
    for (Integer root : roots) {
      pending[size++] = root;
    }
    while (size > 0) {
      int node = pending[--size];
      if (seen.get(node)) {
        continue;
      }
      seen.set(node);
      if (node == BddManager.BDDFalse || node == BddManager.BDDTrue) {
        continue;
      }
      if (size + 2 > pending.length) {
        int[] grown = new int[pending.length * 2];
        System.arraycopy(pending, 0, grown, 0, size);
        pending = grown;
      }
      pending[size++] = bdd.getLow(node);
      pending[size++] = bdd.getHigh(node);
    }
    return seen;
  }

  private static void validateVariables(BddManager manager, BitSet reachable) {
    BDD bdd = manager.getBDD();
    for (int node = reachable.nextSetBit(2); node >= 0; node = reachable.nextSetBit(node + 1)) {
      manager.getVariableDescriptor(bdd.getVar(node));
    }
  }

  private static void writeNodes(Path output, BDD bdd, BitSet reachable) throws IOException {
    try (BufferedWriter writer = Files.newBufferedWriter(output)) {
      for (int node = reachable.nextSetBit(0); node >= 0; node = reachable.nextSetBit(node + 1)) {
        writer.write("{\"id\":");
        writer.write(Integer.toString(node));
        if (node == BddManager.BDDFalse || node == BddManager.BDDTrue) {
          writer.write(",\"terminal\":");
          writer.write(Boolean.toString(node == BddManager.BDDTrue));
        } else {
          writer.write(",\"var\":");
          writer.write(Integer.toString(bdd.getVar(node)));
          writer.write(",\"low\":");
          writer.write(Integer.toString(bdd.getLow(node)));
          writer.write(",\"high\":");
          writer.write(Integer.toString(bdd.getHigh(node)));
        }
        writer.write("}\n");
      }
    }
  }

  private static void writeManifest(
      Path output,
      boolean includeIsps,
      int routeCount,
      Set<Integer> roots,
      BitSet reachable,
      Map<Integer, BddVariableDescriptor> variables)
      throws IOException {
    try (Writer writer = Files.newBufferedWriter(output); JsonWriter json = new JsonWriter(writer)) {
      json.setIndent("  ");
      json.beginObject();
      json.name("format").value(FORMAT);
      json.name("routesFile").value("routes.json");
      json.name("nodesFile").value("nodes.jsonl");
      json.name("includeIsps").value(includeIsps);
      json.name("routeCount").value(routeCount);
      json.name("rootCount").value(roots.size());
      json.name("reachableNodeCount").value(reachable.cardinality());
      json.name("falseTerminal").value(BddManager.BDDFalse);
      json.name("trueTerminal").value(BddManager.BDDTrue);
      json.name("bitNumbering").value("least-significant-bit-is-0");
      json.name("roots").beginArray();
      for (Integer root : roots) {
        json.value(root);
      }
      json.endArray();
      json.name("variables").beginArray();
      for (Map.Entry<Integer, BddVariableDescriptor> entry : variables.entrySet()) {
        writeVariable(json, entry.getKey(), entry.getValue());
      }
      json.endArray();
      json.endObject();
    }
  }

  private static void writeVariable(JsonWriter json, int variable, BddVariableDescriptor descriptor)
      throws IOException {
    json.beginObject();
    json.name("id").value(variable);
    json.name("kind").value(kind(descriptor.getKind()));
    if (descriptor.getBit() != null) {
      json.name("bit").value(descriptor.getBit());
    }
    if (descriptor.getIsp() != null) {
      json.name("isp").value(descriptor.getIsp());
      json.name("asn").value(descriptor.getAsn());
      json.name("ip").value(descriptor.getIp());
    }
    if (descriptor.getPrefixLength() != null) {
      json.name("prefixLength").value(descriptor.getPrefixLength());
    }
    json.endObject();
  }

  private static String kind(BddVariableDescriptor.Kind kind) {
    switch (kind) {
      case PREFIX_IP:
        return "prefixIp";
      case PREFIX_LENGTH:
        return "prefixLength";
      case ISP_CONTROL_PLANE:
        return "ispControlPlane";
      case ISP_DATA_PLANE:
        return "ispDataPlane";
      default:
        throw new IllegalStateException(kind.name());
    }
  }

  private static void writeRoutes(Path output, List<RouteEntry> routes) throws IOException {
    try (Writer writer = Files.newBufferedWriter(output); JsonWriter json = new JsonWriter(writer)) {
      json.setIndent("  ");
      json.beginArray();
      for (RouteEntry entry : routes) {
        writeRoute(json, entry);
      }
      json.endArray();
    }
  }

  private static void writeRoute(JsonWriter json, RouteEntry entry) throws IOException {
    BgpRoute route = entry.route;
    json.beginObject();
    json.name("ownerType").value(entry.ownerType);
    json.name("ownerName").value(entry.ownerName);
    writeNullable(json, "ownerVrf", entry.ownerVrf);
    writeNullable(json, "ownerIsp", entry.ownerIsp);
    json.name("prefixEnvironmentBdd").value(route.getPrefixesBdd());
    writeNullable(json, "nextHopIp", route.getNextHopIp() == null ? null : route.getNextHopIp().toString());
    writeNullable(
        json,
        "nextHopInterface",
        route.getNextHopInterface() == null ? null : route.getNextHopInterface().toString());
    json.name("preference").value(route.getPreference());
    json.name("admin").value(route.getAdmin());
    json.name("tag").value(route.getTag());
    json.name("pathHops").beginArray();
    for (PathHop hop : route.getPath().getHops()) {
      json.value(hop.hopString());
    }
    json.endArray();
    json.name("weight").value(route.getWeight());
    json.name("localPreference").value(route.getLocalPreference());
    writeNullable(json, "asPath", route.getAsPath().getAsString());
    writeNullable(json, "communities", route.getCommunities().toString());
    json.name("origin").value(route.getOrigin().name());
    json.name("med").value(route.getMed());
    json.name("igpCostToNextHop").value(route.getIgpCostToNextHop());
    json.name("bgpRouteType").value(route.getType().name());
    json.name("suppressed").value(route.isSuppressed());
    json.endObject();
  }

  private static void writeNullable(JsonWriter json, String name, String value) throws IOException {
    json.name(name);
    if (value == null) {
      json.nullValue();
    } else {
      json.value(value);
    }
  }

  private static final class RouteEntry {
    private final String ownerType;
    private final String ownerName;
    private final String ownerVrf;
    private final String ownerIsp;
    private final BgpRoute route;

    private RouteEntry(
        String ownerType, String ownerName, String ownerVrf, String ownerIsp, BgpRoute route) {
      this.ownerType = ownerType;
      this.ownerName = ownerName;
      this.ownerVrf = ownerVrf;
      this.ownerIsp = ownerIsp;
      this.route = route;
    }
  }

  public static final class Summary {
    private final int routeCount;
    private final int rootCount;
    private final int reachableNodeCount;

    private Summary(int routeCount, int rootCount, int reachableNodeCount) {
      this.routeCount = routeCount;
      this.rootCount = rootCount;
      this.reachableNodeCount = reachableNodeCount;
    }

    public int getRouteCount() {
      return routeCount;
    }

    public int getRootCount() {
      return rootCount;
    }

    public int getReachableNodeCount() {
      return reachableNodeCount;
    }
  }
}
