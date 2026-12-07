package it.cnr.istc.pst.mc;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.OWL;
import org.apache.jena.vocabulary.RDF;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import it.cnr.istc.pst.mc.api.TaskPlanningController;
import it.cnr.istc.pst.mc.service.ContextReasonerService;
import it.cnr.istc.pst.mc.service.KnowledgeAbstractionService;

/** Reproduces the graph and grounding counts reported in the manuscript. */
@SpringBootTest
class CognitionEvaluationTests {
    private static final String MC = "http://pst.istc.cnr.it/ontologies/2026/metacognition#";
    private static final String EX = "http://pst.istc.cnr.it/ontologies/2026/mobipick-abox#";
    private static final String EXP = "http://pst.istc.cnr.it/ontologies/2026/mobipick-experiment#";
    private static final String DUL = "http://www.loa-cnr.it/ontologies/DUL.owl#";
    private static final String SOHO = "http://pst.istc.cnr.it/ontologies/2019/01/soho#";
    private static final List<String> FUNCTIONS = List.of("MoveTo", "PickGraspable", "PlaceGraspable", "StoreGraspable");
    private static final List<String> TASKS = List.of("AtomicPickPlace", "CompoundPickPlace", "PickPlaceGraspable");
    private static final List<String> GOALS = List.of("ClearObject", "ClearTable");

    @Autowired private ContextReasonerService knowledge;
    @Autowired private KnowledgeAbstractionService abstraction;
    @Autowired private TaskPlanningController planning;

    @Test
    void reproduceManuscriptEvaluation() throws IOException {
        var ontology = ModelFactory.createDefaultModel();
        try (var input = getClass().getResourceAsStream("/onto/mc_v0.4.rdf")) {
            RDFDataMgr.read(ontology, input, Lang.RDFXML);
        }
        String header = "scenario,ontologyTriples,namedOwlClasses,inputABoxTriples,assertedTriples,inferredViewTriples,"
                + "interactingObjects,move,pick,place,store,actionSchemas,atomic,compound,pickPlace,taskSchemas,"
                + "clearObject,clearTable,goalSchemas,goalsWithNumericOption,goalsRequiringNumeric,medianReasoningMillis";
        var rows = new ArrayList<>(List.of(header));
        long namedClasses = ontology.listResourcesWithProperty(RDF.type, OWL.Class).toList().stream()
                .filter(Resource::isURIResource).distinct().count();
        long ontologySize = ontology.size();
        writeOntologyInventory(ontology);
        ontology.close();
        try {
            Row baseline = run("baseline", "baseline", model -> {});
            Row capacityOne = run("capacity-1", "box_capacity_1", model -> {});
            Row capacityTwo = run("capacity-2", "box_capacity_2", model -> {});
            Row noGrasp = run("no-grasp", "box_capacity_2",
                    model -> removeCapability(model, "mobipick_grasp_capability", SOHO + "GraspObjectCapability"));
            Row noNavigation = run("no-navigation", "box_capacity_2",
                    model -> removeCapability(model, "mobipick_navigation_capability", MC + "NavigationCapability"));
            verifyExpectedCounts(baseline, 12, 3, 0);
            verifyExpectedCounts(capacityOne, 12, 4, 2);
            verifyExpectedCounts(capacityTwo, 12, 4, 5);
            verifyExpectedCounts(noGrasp, 12, 0, 0);
            verifyExpectedCounts(noNavigation, 0, 0, 0);
            for (Row row : List.of(baseline, capacityOne, capacityTwo, noGrasp, noNavigation)) {
                rows.add(row.csv(ontologySize, namedClasses));
            }
            int previous = capacityTwo.functions().values().stream().mapToInt(Integer::intValue).sum();
            for (int extra : new int[] {4, 8, 16, 32}) {
                Row scaled = run("capacity-2-plus-" + extra, "box_capacity_2", model -> addCargo(model, extra));
                verifyExpectedCounts(scaled, 12, 4 + extra, 5 + 2 * extra);
                int functions = scaled.functions().values().stream().mapToInt(Integer::intValue).sum();
                assertThat(functions).isGreaterThan(previous);
                assertThat(scaled.actionSchemas()).isEqualTo(capacityTwo.actionSchemas());
                previous = functions;
                rows.add(scaled.csv(ontologySize, namedClasses));
            }
        } finally {
            knowledge.loadMobipickUc1();
        }
        Path output = Path.of("target", "cognition-evaluation.csv");
        Files.write(output, rows);
        rows.forEach(System.out::println);
    }

    /** Fixture oracle based on the navigation links, eligible cargo and capacity profiles. */
    private static void verifyExpectedCounts(Row row, int moves, int picks, int stores) {
        assertThat(row.functions()).as(row.scenario() + " functions").containsExactlyInAnyOrderEntriesOf(
                Map.of("MoveTo", moves, "PickGraspable", picks, "PlaceGraspable", 2 * picks, "StoreGraspable", stores));
        assertThat(row.tasks()).as(row.scenario() + " tasks").containsExactlyInAnyOrderEntriesOf(
                Map.of("AtomicPickPlace", picks, "CompoundPickPlace", stores, "PickPlaceGraspable", picks));
        assertThat(row.goals()).as(row.scenario() + " goals").containsExactlyInAnyOrderEntriesOf(
                Map.of("ClearObject", picks, "ClearTable", picks == 0 ? 0 : 2));
    }

    /** Rebind and traverse the graph to force lazy Jena deductions. Discard the first two runs. */
    private double medianReasoningMillis() {
        var samples = new long[5];
        for (int run = -2; run < samples.length; run++) {
            long start = System.nanoTime();
            knowledge.refreshInference();
            knowledge.readInferredModel(model -> {
                var statements = model.listStatements();
                try {
                    while (statements.hasNext()) {
                        statements.nextStatement();
                    }
                } finally {
                    statements.close();
                }
                return null;
            });
            if (run >= 0) {
                samples[run] = System.nanoTime() - start;
            }
        }
        java.util.Arrays.sort(samples);
        return samples[samples.length / 2] / 1_000_000.0;
    }

    /** Counts local declarations in the loaded document and lists each class once by its main role. */
    private static void writeOntologyInventory(Model ontology) throws IOException {
        var groups = Map.of(
                "primitive functions", FUNCTIONS,
                "tasks and goals", java.util.stream.Stream.concat(TASKS.stream(), GOALS.stream()).toList(),
                "reasoning methods", List.of("ReasoningMethod", "PlanningMethod", "ClassicalPlanning",
                        "NumericPlanning", "TemporalPlanning"),
                "alignments", List.of("BeliefAlignment", "QualityBindingAlignment", "GraspBinding",
                        "ContainerBinding", "RegionGuardAlignment", "RegionChangeAlignment",
                        "TripleAssertionAlignment", "ConnectAssertionAlignment"),
                "embodiment and capabilities", List.of("EmbodiedAgent", "RobotEmbodiment", "RobotPart",
                        "GraspRefPart", "GraspingReferencePart", "NavRefPart", "NavigationReferencePart",
                        "NavigationCapability"));
        var classGroups = new TreeMap<String, String>();
        groups.forEach((group, types) -> types.forEach(type -> {
            assertThat(classGroups.put(MC + type, group)).isNull();
            assertThat(ontology.contains(ontology.createResource(MC + type), RDF.type, OWL.Class)).isTrue();
        }));
        var rows = new ArrayList<>(List.of("kind,group,iri"));
        declaredIris(ontology, OWL.Class).forEach(iri -> classGroups.putIfAbsent(iri, "environment and state"));
        declaredIris(ontology, OWL.ObjectProperty).forEach(iri -> rows.add("objectProperty,," + iri));
        declaredIris(ontology, OWL.DatatypeProperty).forEach(iri -> rows.add("datatypeProperty,," + iri));
        classGroups.forEach((iri, group) -> rows.add("class," + group + "," + iri));
        Files.write(Path.of("target", "cognition-ontology-inventory.csv"), rows);
    }

    private static List<String> declaredIris(Model ontology, Resource kind) {
        return ontology.listResourcesWithProperty(RDF.type, kind).toList().stream()
                .filter(resource -> resource.isURIResource() && resource.getURI().startsWith(MC))
                .map(Resource::getURI).distinct().sorted().toList();
    }

    private Row run(String name, String fixture, Consumer<Model> configure) throws IOException {
        var abox = ModelFactory.createDefaultModel();
        try (var input = getClass().getResourceAsStream("/onto/aboxes/mobipick_" + fixture + "_part_aware.ttl")) {
            RDFDataMgr.read(abox, input, Lang.TURTLE);
        }
        configure.accept(abox);
        long inputSize = abox.size();
        knowledge.loadABoxScenario(name, abox);
        abox.close();
        double reasoningMillis = medianReasoningMillis();
        var grouped = abstraction.abstractCurrentKnowledge().schemas();
        var hierarchy = planning.taskPlanning().schemas();
        long assertedSize = knowledge.readRawModel(Model::size);
        var result = knowledge.readInferredModel(model -> new Row(name, inputSize,
                assertedSize, model.listStatements().toSet().size(),
                count(model, "InteractingObject"), counts(model, FUNCTIONS), counts(model, TASKS), counts(model, GOALS),
                grouped.size(),
                (int) hierarchy.stream().filter(schema -> TASKS.contains(schema.type())).count(),
                (int) hierarchy.stream().filter(schema -> GOALS.contains(schema.type())).count(),
                hierarchy.stream().filter(schema -> GOALS.contains(schema.type())
                        && schema.requiredPlanning().equals("NumericPlanning")).mapToInt(schema -> schema.groundings().size()).sum(),
                (int) hierarchy.stream().filter(schema -> GOALS.contains(schema.type()))
                        .flatMap(schema -> schema.groundings().stream())
                        .filter(goal -> goal.minimumPlanning().equals("NumericPlanning")).count(), reasoningMillis));
        for (String type : FUNCTIONS) {
            assertThat(grouped.stream().filter(schema -> schema.functionType().equals(type))
                    .mapToInt(schema -> schema.groundingCount()).sum()).isEqualTo(result.functions().get(type));
        }
        return result;
    }

    private static void removeCapability(Model model, String individual, String type) {
        model.remove(model.createResource(EX + individual), RDF.type, model.createResource(type));
    }

    /** Adds distinct unit-demand cargo at an existing, reachable pickup site. */
    private static void addCargo(Model model, int extra) {
        var table = model.createResource(EX + "table1");
        var contents = model.createProperty(EXP + "tableContents");
        var members = new ArrayList<>(table.getPropertyResourceValue(contents)
                .as(org.apache.jena.rdf.model.RDFList.class).asJavaList());
        table.getPropertyResourceValue(contents).as(org.apache.jena.rdf.model.RDFList.class).removeList();
        model.removeAll(table, contents, null);
        for (int i = 1; i <= extra; i++) {
            var cargo = model.createResource(EX + "extraCargo" + i);
            var pose = model.createResource(EX + "extraCargoPose" + i);
            cargo.addProperty(RDF.type, model.createResource(MC + "InteractingObject"))
                    .addLiteral(model.createProperty(MC + "hasStorageDemand"), java.math.BigDecimal.ONE)
                    .addProperty(model.createProperty(DUL + "hasQuality"), pose)
                    .addProperty(model.createProperty(EXP + "initiallyAt"), model.createResource(EX + "place1"));
            pose.addProperty(RDF.type, model.createResource(MC + "Pose"))
                    .addProperty(model.createProperty(DUL + "hasRegion"), model.createResource(EX + "region_place1"));
            model.createResource(EX + "nav1_reachability").addProperty(model.createProperty(MC + "connects"), cargo);
            members.add(cargo);
        }
        table.addProperty(contents, model.createList(members.iterator()));
    }

    private static int count(Model model, String type) {
        return model.listResourcesWithProperty(RDF.type, model.createResource(MC + type)).toSet().size();
    }

    private static Map<String, Integer> counts(Model model, List<String> types) {
        return types.stream().collect(Collectors.toMap(type -> type, type -> count(model, type), (a, b) -> a, TreeMap::new));
    }

    private record Row(String scenario, long input, long asserted, long visible, int objects,
            Map<String, Integer> functions, Map<String, Integer> tasks, Map<String, Integer> goals, int actionSchemas,
            int taskSchemas, int goalSchemas, int numericOptions, int numericRequired, double medianReasoningMillis) {
        private String csv(long ontology, long classes) {
            return String.join(",", scenario, "" + ontology, "" + classes, "" + input, "" + asserted,
                    "" + visible, "" + objects, fields(FUNCTIONS, functions), "" + actionSchemas,
                    fields(TASKS, tasks), "" + taskSchemas, fields(GOALS, goals), "" + goalSchemas,
                    "" + numericOptions, "" + numericRequired, "" + medianReasoningMillis);
        }

        private static String fields(List<String> order, Map<String, Integer> counts) {
            return order.stream().map(type -> counts.get(type).toString()).collect(Collectors.joining(","));
        }
    }
}
