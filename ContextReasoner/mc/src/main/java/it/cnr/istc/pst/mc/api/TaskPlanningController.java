package it.cnr.istc.pst.mc.api;

import static it.cnr.istc.pst.mc.semantics.MetacognitionDictionary.NS;
import static it.cnr.istc.pst.mc.semantics.MetacognitionDictionary.NS_DUL;
import static it.cnr.istc.pst.mc.semantics.MetacognitionDictionary.NS_SOHO;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import it.cnr.istc.pst.mc.service.ContextReasonerService;

/** Read-only projection of the task and goal candidates produced by Jena. */
@RestController
public class TaskPlanningController {
    private static final String EXP = "http://pst.istc.cnr.it/ontologies/2026/mobipick-experiment#";
    private static final String TARGET = NS_SOHO + "hasTarget";
    private static final String CONSTITUENT = NS_DUL + "hasConstituent";
    private static final List<Shape> SHAPES = List.of(
            new Shape("AtomicPickPlace", "sequence", List.of("PickGraspable", "PlaceGraspable")),
            new Shape("CompoundPickPlace", "sequence",
                    List.of("PickGraspable", "StoreGraspable", "PlaceGraspable")),
            new Shape("PickPlaceGraspable", "oneOf", List.of("AtomicPickPlace", "CompoundPickPlace")),
            new Shape("ClearObject", "allOf", List.of("PickPlaceGraspable")),
            new Shape("ClearTable", "allOf", List.of("PickPlaceGraspable")));

    private final ContextReasonerService knowledge;

    public TaskPlanningController(ContextReasonerService knowledge) {
        this.knowledge = knowledge;
    }

    @GetMapping("/metacognition/api/task-planning")
    public TaskPlanning taskPlanning() {
        return knowledge.readInferredModel(this::describe);
    }

    private TaskPlanning describe(Model model) {
        List<TaskSchema> schemas = new ArrayList<>();
        Map<String, String> entityLabels = new TreeMap<>();
        for (Shape shape : SHAPES) {
            Map<String, List<Grounding>> byPlanning = new TreeMap<>();
            for (Resource node : model.listResourcesWithProperty(RDF.type, model.createResource(NS + shape.type())).toList()) {
                if (model.contains(node, RDF.type, model.createResource(NS_SOHO + "Function"))) continue;
                List<Resource> methods = objects(model, node, NS + "requiresReasoning");
                if (methods.isEmpty()) continue;
                Resource planning = methods.stream().max(Comparator
                        .comparingInt((Resource method) -> planningRank(model, method))
                        .thenComparing(TaskPlanningController::id)).orElseThrow();
                String planningType = planningRank(model, planning) == 1 ? "NumericPlanning" : "ClassicalPlanning";
                List<Step> steps = new ArrayList<>();
                boolean clearsTable = shape.type().equals("ClearTable");
                Resource target = clearsTable ? null : first(model, node, TARGET);
                Resource destination = first(model, node, NS + "hasDestination");
                Resource site = first(model, node, EXP + "placementSite");
                Resource container = first(model, node, EXP + "transportContainer");
                Resource source = clearsTable ? first(model, node, EXP + "sourceTable") : first(model, target, EXP + "originTable");
                for (String role : List.of("pickStep", "storeStep", "placeStep")) {
                    for (Resource function : objects(model, node, EXP + role)) {
                        steps.add(new Step(role, id(function), label(model, entityLabels, first(model, function, TARGET)),
                                label(model, entityLabels, first(model, function, EXP + "atRegion")),
                                label(model, entityLabels, role.equals("storeStep") ? container
                                        : first(model, function, EXP + "destinationObject")),
                                label(model, entityLabels, first(model, function, EXP + "placementSite")),
                                role.equals("storeStep") ? capacityTransition(model, function) : null));
                    }
                }
                List<Resource> constituents = objects(model, node, CONSTITUENT);
                List<String> deliveredObjects = objects(model, node, TARGET).stream()
                        .map(object -> label(model, entityLabels, object)).toList();
                var grounding = new Grounding(id(node), label(model, entityLabels, target),
                        label(model, entityLabels, destination), label(model, entityLabels, site),
                        label(model, entityLabels, container), id(planning),
                        deliveredObjects, constituents.stream().map(TaskPlanningController::id).toList(), steps,
                        minimumPlanning(model, shape.type(), node), label(model, entityLabels, source));
                byPlanning.computeIfAbsent(planningType, ignored -> new ArrayList<>()).add(grounding);
            }
            byPlanning.forEach((planning, groundings) -> {
                groundings.sort(Comparator.comparing(Grounding::id));
                schemas.add(new TaskSchema(shape.type(), shape.composition(), shape.members(), planning, groundings));
            });
        }
        return new TaskPlanning(schemas, entityLabels);
    }

    // A task can choose any one method. A goal must cover every constituent task.
    // The strongest available method is still exposed separately on TaskSchema.
    private static String minimumPlanning(Model model, String type, Resource node) {
        boolean numeric;
        if (type.equals("PickPlaceGraspable")) {
            numeric = objects(model, node, CONSTITUENT).stream().allMatch(method ->
                    model.contains(method, RDF.type, model.createResource(NS + "CompoundPickPlace")));
        } else if (type.equals("ClearObject") || type.equals("ClearTable")) {
            numeric = objects(model, node, CONSTITUENT).stream()
                    .anyMatch(task -> minimumPlanning(model, "PickPlaceGraspable", task).equals("NumericPlanning"));
        } else {
            numeric = type.equals("CompoundPickPlace");
        }
        return numeric ? "NumericPlanning" : "ClassicalPlanning";
    }

    private static int planningRank(Model model, Resource method) {
        return model.contains(method, RDF.type, model.createResource(NS + "NumericPlanning")) ? 1 : 0;
    }

    private static CapacityTransition capacityTransition(Model model, Resource function) {
        for (Resource alignment : objects(model, function, NS + "assertsAlignment")) {
            Resource before = first(model, alignment, NS + "hasInitialValue");
            Resource after = first(model, alignment, NS + "hasResultingValue");
            if (before == null || after == null) continue;
            var beforeValue = before.getProperty(model.createProperty(NS + "hasCapacity"));
            var afterValue = after.getProperty(model.createProperty(NS + "hasCapacity"));
            if (beforeValue != null && afterValue != null && beforeValue.getObject().isLiteral()
                    && afterValue.getObject().isLiteral()) {
                return new CapacityTransition(id(before), id(after),
                        beforeValue.getLiteral().getLexicalForm(), afterValue.getLiteral().getLexicalForm());
            }
        }
        return null;
    }

    private static List<Resource> objects(Model model, Resource subject, String predicate) {
        return model.listObjectsOfProperty(subject, model.createProperty(predicate)).toList().stream()
                .filter(RDFNode::isResource).map(RDFNode::asResource)
                .sorted(Comparator.comparing(TaskPlanningController::id)).toList();
    }

    private static String firstId(Model model, Resource subject, String predicate) {
        Resource resource = first(model, subject, predicate);
        return resource == null ? null : id(resource);
    }

    private static Resource first(Model model, Resource subject, String predicate) {
        return subject == null ? null : objects(model, subject, predicate).stream().findFirst().orElse(null);
    }

    private static String label(Model model, Map<String, String> labels, Resource resource) {
        if (resource == null) return null;
        String key = id(resource);
        for (String predicate : List.of(NS_SOHO + "hasLabel", org.apache.jena.vocabulary.RDFS.label.getURI(),
                NS + "hasSymbol")) {
            var value = model.listObjectsOfProperty(resource, model.createProperty(predicate)).toList().stream()
                    .filter(RDFNode::isLiteral).map(node -> node.asLiteral().getString()).sorted().findFirst();
            if (value.isPresent()) {
                labels.put(key, value.get());
                break;
            }
        }
        return key;
    }

    private static String id(Resource resource) {
        return resource.isAnon() ? "_:" + resource.getId().getLabelString() : resource.getURI();
    }

    private record Shape(String type, String composition, List<String> members) { }
    public record TaskPlanning(List<TaskSchema> schemas, Map<String, String> entityLabels) { }
    public record TaskSchema(String type, String composition, List<String> memberTypes,
            String requiredPlanning, List<Grounding> groundings) { }
    public record Grounding(String id, String target, String destination, String placementSite, String container,
            String planningMethod, List<String> deliveredObjects, List<String> constituents, List<Step> steps,
            String minimumPlanning, String sourceTable) { }
    public record Step(String role, String function, String target, String region, String destination,
            String placementSite, CapacityTransition capacityTransition) { }
    public record CapacityTransition(String initialRegion, String resultingRegion, String before, String after) { }
}
