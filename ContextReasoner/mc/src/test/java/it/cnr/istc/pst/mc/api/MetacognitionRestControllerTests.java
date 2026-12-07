package it.cnr.istc.pst.mc.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import it.cnr.istc.pst.mc.service.ContextReasonerService;
import it.cnr.istc.pst.mc.service.KnowledgeAbstractionService;

@SpringBootTest
@AutoConfigureMockMvc
class MetacognitionRestControllerTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ContextReasonerService knowledge;

    @Autowired
    private KnowledgeAbstractionService abstraction;

    @Autowired
    private TaskPlanningController taskPlanning;

    @Test
    void abstractionEndpointReturnsJsonResponse() throws Exception {
        knowledge.loadMobipickUc1();

        mvc.perform(get("/metacognition/api/abstraction"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.schemas").isArray());
    }

    @Test
    void groundingInspectionEndpointReturnsJsonResponse() throws Exception {
        knowledge.loadMobipickUc1();
        String signatureId = abstraction.abstractCurrentKnowledge().schemas().stream()
                .filter(schema -> schema.functionType().equals("MoveTo"))
                .findFirst().orElseThrow().signatureId();

        mvc.perform(get("/metacognition/api/abstraction/{signatureId}/groundings", signatureId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.schema.functionType").value("MoveTo"))
                .andExpect(jsonPath("$.schema.alignmentConstraints").isArray())
                .andExpect(jsonPath("$.groundings[0].triples").isArray());
    }

    @Test
    void knowledgeEditorEndpointReturnsJsonResponse() throws Exception {
        knowledge.loadMobipickUc1();

        mvc.perform(get("/metacognition/api/knowledge/abox"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.triples").isArray())
                .andExpect(jsonPath("$.resourceLabels").isMap())
                .andExpect(jsonPath("$.inferenceDirty").value(false))
                .andExpect(jsonPath("$.triples[0].subject.kind").exists());
    }

    @Test
    void physicalEntitiesEndpointReturnsAssertedTypesAndLabels() throws Exception {
        String entities = "http://pst.istc.cnr.it/ontologies/2026/mobipick-abox#";
        String mc = "http://pst.istc.cnr.it/ontologies/2026/metacognition#";
        mvc.perform(post("/metacognition/api/knowledge/scenarios/{scenarioId}/load",
                        "mobipick_baseline_part_aware"))
                .andExpect(status().isOk());

        mvc.perform(get("/metacognition/api/knowledge/abox/entities"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.entities[?(@.id == '%srelay1')].label", entities).value("relay1"))
                .andExpect(jsonPath("$.entities[?(@.id == '%srelay1')].types[0]", entities)
                        .value(mc + "InteractingObject"))
                .andExpect(jsonPath("$.entities[?(@.id == '%stable3')]", entities).exists())
                .andExpect(jsonPath("$.entities[?(@.id == '%srelay1_pose')]", entities).doesNotExist());
    }

    @Test
    void taskDestinationsFollowTheRequestedTableAndPreserveAssertedTargets() {
        String mcExperiment = "http://pst.istc.cnr.it/ontologies/2026/mobipick-experiment#";
        String entities = "http://pst.istc.cnr.it/ontologies/2026/mobipick-abox#";
        var fixture = org.apache.jena.rdf.model.ModelFactory.createDefaultModel();
        try (var input = getClass().getResourceAsStream("/onto/aboxes/mobipick_baseline_part_aware.ttl")) {
            org.apache.jena.riot.RDFDataMgr.read(fixture, input, org.apache.jena.riot.Lang.TURTLE);
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        }
        var predicate = fixture.createProperty(mcExperiment + "goalDestinationTable");
        var request = fixture.createResource(entities + "mobipick_baseline");
        assertThat(fixture.contains(request, predicate, fixture.createResource(entities + "table3"))).isTrue();
        for (String table : new String[] {"table3", "table1"}) {
            var destination = fixture.createResource(entities + table);
            fixture.removeAll(request, predicate, null);
            fixture.add(request, predicate, destination);
            knowledge.loadABoxScenario("test-destination-" + table, fixture);
            var schemas = taskPlanning.taskPlanning().schemas();
            assertThat(schemas).isNotEmpty().allSatisfy(schema ->
                    assertThat(schema.groundings()).isNotEmpty().allSatisfy(grounding -> {
                        assertThat(grounding.destination()).isEqualTo(destination.getURI());
                        assertThat(grounding.placementSite()).isEqualTo(entities + "place" + table.substring(5));
                        assertThat(grounding.deliveredObjects()).isNotEmpty()
                                .allMatch(object -> !object.startsWith(entities + "table"));
                        if (schema.type().equals("ClearTable")) {
                            assertThat(grounding.target()).isNull();
                            assertThat(grounding.sourceTable()).isIn(entities + "table1", entities + "table2");
                        } else {
                            assertThat(grounding.target()).isNotNull().doesNotStartWith(entities + "table");
                        }
                        if (schema.type().equals("AtomicPickPlace")) {
                            assertThat(grounding.target()).isIn(entities + "drill1", entities + "relay1", entities + "screwdriver1");
                            assertThat(grounding.sourceTable()).isIn(entities + "table1", entities + "table2");
                            var place = grounding.steps().get(1);
                            assertThat(place.target()).isEqualTo(grounding.target());
                            assertThat(place.destination()).isEqualTo(destination.getURI());
                            assertThat(place.placementSite()).isEqualTo(grounding.placementSite());
                        }
                    }));
        }
    }

    @Test
    void taskPlanningExposesAlternativesCompleteTableGoalsAndPlanningRequirements() throws Exception {
        for (String scenario : new String[] {"baseline", "box_capacity_1", "box_capacity_2"}) {
            mvc.perform(post("/metacognition/api/knowledge/scenarios/{scenarioId}/load",
                    "mobipick_" + scenario + "_part_aware")).andExpect(status().isOk());
            var result = mvc.perform(get("/metacognition/api/task-planning"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.schemas[?(@.type == 'AtomicPickPlace')]").isNotEmpty())
                    .andExpect(jsonPath("$.schemas[?(@.type == 'ClearObject')]").isNotEmpty());
            if (scenario.equals("baseline")) {
                result.andExpect(jsonPath("$.schemas[?(@.type == 'CompoundPickPlace')]").isEmpty())
                        .andExpect(jsonPath("$.schemas[?(@.type == 'ClearTable')].groundings[*]").isNotEmpty());
            } else {
                result.andExpect(jsonPath("$.schemas[?(@.type == 'CompoundPickPlace')].requiredPlanning")
                                .value(org.hamcrest.Matchers.contains("NumericPlanning")))
                        .andExpect(jsonPath("$.schemas[?(@.type == 'ClearTable' && @.requiredPlanning == 'NumericPlanning')]")
                                .isNotEmpty());
                var report = taskPlanning.taskPlanning();
                var methods = report.schemas().stream()
                        .filter(schema -> schema.type().equals("CompoundPickPlace"))
                        .flatMap(schema -> schema.groundings().stream()).toList();
                assertThat(methods).isNotEmpty().allSatisfy(method -> {
                    assertThat(method.container()).endsWith("#box1");
                    assertThat(method.steps()).extracting(TaskPlanningController.Step::role)
                            .containsExactly("pickStep", "storeStep", "placeStep");
                    assertThat(method.steps().get(1).target()).isEqualTo(method.target());
                    assertThat(method.steps().get(2).target()).isEqualTo(method.container());
                });
                assertThat(methods.stream().anyMatch(method -> method.target().endsWith("#drill1")))
                        .isEqualTo(scenario.equals("box_capacity_2"));
                if (scenario.equals("box_capacity_2")) {
                    var relayStores = methods.stream().map(method -> method.steps().get(1))
                            .filter(step -> step.target().endsWith("#relay1")).toList();
                    var screwdriverStores = methods.stream().map(method -> method.steps().get(1))
                            .filter(step -> step.target().endsWith("#screwdriver1")).toList();
                    assertThat(relayStores).anySatisfy(first -> {
                        assertThat(first.capacityTransition().initialRegion()).endsWith("#box1_capacity_region");
                        assertThat(screwdriverStores).anySatisfy(second -> {
                            assertThat(second.capacityTransition().initialRegion())
                                    .isEqualTo(first.capacityTransition().resultingRegion());
                            assertThat(second.capacityTransition().resultingRegion()).endsWith("#box1_full_region");
                        });
                    });
                }
                var methodIds = methods.stream().map(TaskPlanningController.Grounding::id).toList();
                var numericTaskIds = report.schemas().stream().filter(schema -> schema.type().equals("PickPlaceGraspable"))
                        .flatMap(schema -> schema.groundings().stream())
                        .filter(task -> task.constituents().stream().anyMatch(methodIds::contains))
                        .map(TaskPlanningController.Grounding::id).toList();
                assertThat(report.schemas().stream()
                        .filter(schema -> schema.type().startsWith("Clear") && schema.requiredPlanning().equals("NumericPlanning"))
                        .flatMap(schema -> schema.groundings().stream()).toList()).isNotEmpty().allSatisfy(goal -> {
                            assertThat(goal.constituents()).anyMatch(numericTaskIds::contains);
                            assertThat(goal.minimumPlanning()).isEqualTo("ClassicalPlanning");
                        });
            }
        }
    }

    @Test
    void storeGroundingsRespectCapacityAndKeepOversizedObjectsPlaceable() throws Exception {
        for (int capacity : new int[] {1, 2}) {
            mvc.perform(post("/metacognition/api/knowledge/scenarios/{scenarioId}/load",
                    "mobipick_box_capacity_" + capacity + "_part_aware"))
                    .andExpect(status().isOk());

            var store = abstraction.abstractCurrentKnowledge().schemas().stream()
                    .filter(schema -> schema.functionType().equals("StoreGraspable")).toList();
            assertThat(store).hasSize(1).allSatisfy(schema ->
                    assertThat(schema.numericConstraints()).extracting(constraint -> constraint.operator())
                            .containsExactly(">", "<="));
            assertThat(store.get(0).groundingCount()).isEqualTo(capacity == 2 ? 5 : 2);
            var alignments = store.get(0).alignmentConstraints();
            var grasp = alignments.stream().filter(alignment ->
                    alignment.association().equals("requiresAlignment")
                            && alignment.alignmentType().equals("QualityBindingAlignment"))
                    .findFirst().orElseThrow();
            assertThat(alignments).anySatisfy(alignment -> {
                assertThat(alignment.alignmentType()).isEqualTo("RegionChangeAlignment");
                assertThat(alignment.initialValues()).isEqualTo(grasp.values());
                assertThat(alignment.resultingValues()).isNotEqualTo(grasp.values());
            });
            mvc.perform(get("/metacognition/api/abstraction/{signatureId}/groundings",
                            store.get(0).signatureId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.schema.numericConstraints[1].operator").value("<="))
                    .andExpect(jsonPath("$.groundings[0].triples[?(@.predicate == 'hasStorageDemand')]").exists());
            assertThat(knowledge.select(false, """
                    PREFIX mc: <http://pst.istc.cnr.it/ontologies/2026/metacognition#>
                    PREFIX dul: <http://www.loa-cnr.it/ontologies/DUL.owl#>
                    PREFIX ex: <http://pst.istc.cnr.it/ontologies/2026/mobipick-abox#>
                    SELECT ?region WHERE {
                      ex:box1_containment dul:hasRegion ?region ; mc:hasFullCapacityRegion ?region .
                    }
                    """).hasNext()).isFalse();
            assertThat(hasGroundedTarget("StoreGraspable", "drill1")).isEqualTo(capacity == 2);
            assertThat(hasGroundedTarget("PlaceGraspable", "drill1")).isTrue();
            assertThat(hasGroundedTarget("PickGraspable", "drill1")).isTrue();
            assertThat(hasGroundedTarget("PickGraspable", "box1")).isTrue();
            assertThat(hasGroundedTarget("PlaceGraspable", "box1")).isTrue();
            assertThat(hasGroundedTarget("StoreGraspable", "box1")).isFalse();
        }
    }

    private boolean hasGroundedTarget(String function, String object) {
        return knowledge.select(false, """
                PREFIX mc: <http://pst.istc.cnr.it/ontologies/2026/metacognition#>
                PREFIX soho: <http://pst.istc.cnr.it/ontologies/2019/01/soho#>
                PREFIX ex: <http://pst.istc.cnr.it/ontologies/2026/mobipick-abox#>
                SELECT ?action WHERE { ?action a mc:%s ; soho:hasTarget ex:%s }
                """.formatted(function, object)).hasNext();
    }

    @Test
    void bundledABoxScenariosCanBeDiscoveredAndLoaded() throws Exception {
        mvc.perform(get("/metacognition/api/knowledge/scenarios"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.scenarios[?(@.id == 'mobipick_baseline_part_aware')]").exists());

        mvc.perform(post("/metacognition/api/knowledge/scenarios/{scenarioId}/load",
                        "mobipick_baseline_part_aware"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("mobipick_baseline_part_aware"))
                .andExpect(jsonPath("$.active").value(true));

        mvc.perform(get("/metacognition/api/knowledge/abox"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.triples").isNotEmpty())
                .andExpect(jsonPath("$.inferenceDirty").value(false));

        String pickPremises = """
                PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
                PREFIX dul: <http://www.loa-cnr.it/ontologies/DUL.owl#>
                PREFIX soho: <http://pst.istc.cnr.it/ontologies/2019/01/soho#>
                PREFIX mc: <http://pst.istc.cnr.it/ontologies/2026/metacognition#>
                SELECT * WHERE {
                  ?a dul:hasConstituent ?e . ?e a mc:RobotEmbodiment ; dul:hasPart ?gripper, ?navigationPart .
                  ?gripper a mc:RobotPart ; dul:hasRole ?role ; dul:hasQuality ?g, ?gp .
                  ?role a mc:GraspingReferencePart .
                  ?g a soho:GraspObjectCapability . ?gp a mc:Pose .
                  ?navigationPart a mc:RobotPart ; dul:hasRole ?navigationRole ; dul:hasQuality ?n, ?np .
                  ?navigationRole a mc:NavigationReferencePart .
                  ?n a mc:NavigationCapability . ?np a mc:Pose .
                  ?l a mc:NavigationLocation ; dul:hasQuality ?r, ?lp .
                  ?r a mc:ReachabilityDisposition ; mc:connects ?o . ?o a mc:InteractingObject ; dul:hasQuality ?op .
                  ?lp a mc:Pose ; dul:hasRegion ?lr . ?op a mc:Pose ; dul:hasRegion ?or .
                } LIMIT 1
                """;
        assertThat(knowledge.select(false, pickPremises).hasNext())
                .as("the loaded Turtle ABox must satisfy the PickGraspable rule premises").isTrue();

        mvc.perform(get("/metacognition/api/abstraction"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemas[?(@.functionType == 'MoveTo')]").exists())
                .andExpect(jsonPath("$.schemas[?(@.functionType == 'PickGraspable')]").exists())
                .andExpect(jsonPath("$.schemas[?(@.functionType == 'PlaceGraspable')]").exists());
        assertThat(abstraction.abstractCurrentKnowledge().schemas().stream()
                .filter(schema -> schema.functionType().equals("PlaceGraspable")).toList())
                .as("baseline Place schemas").singleElement();

        for (String scenarioId : new String[] {
                "mobipick_box_capacity_1_part_aware",
                "mobipick_box_capacity_2_part_aware" }) {
            mvc.perform(post("/metacognition/api/knowledge/scenarios/{scenarioId}/load", scenarioId))
                    .andExpect(status().isOk());
            mvc.perform(get("/metacognition/api/abstraction"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.schemas[?(@.functionType == 'PickGraspable')]").exists())
                    .andExpect(jsonPath("$.schemas[?(@.functionType == 'PlaceGraspable')]").exists());
            assertThat(abstraction.abstractCurrentKnowledge().schemas().stream()
                    .filter(schema -> schema.functionType().equals("PlaceGraspable")).toList())
                    .as(scenarioId + " Place schemas").singleElement();
        }
    }
}
