# MetaCognition Context Reasoner

The Context Reasoner is a Spring Boot application that maintains an Apache Jena
knowledge graph for robot metacognition. It combines an OWL/RDF domain model with
Jena production rules to infer which robot Functions are feasible in the current
context. It then exposes both the inferred graph and a higher-level abstraction of
grounded Function individuals through REST APIs and browser-based inspection tools.

The project is intended for researchers and developers who want to:

- describe robot embodiments, capabilities, qualities, and environmental state;
- materialize contextual Function instances such as `MoveTo` from the current ABox;
- inspect raw and inferred knowledge with SPARQL;
- browse the asserted scenario ABox and explicitly refresh inference;
- discover and load distributable Turtle ABoxes from `onto/aboxes`;
- abstract grounded Functions into deterministic, typed action schemas;
- inspect the Function and Belief Alignment subgraphs supporting each schema; and
- extend the ontology and production rules with new cognitive functionality.

The current implementation is a context reasoner and abstraction/inspection layer.
It does not execute robot actions or apply inferred planning effects to the factual
world state.

## Semantic model

The ontology distinguishes current factual knowledge from inferred
**meta-knowledge** about possible Functions.

A Function is grounded by Jena rules when its contextual requirements are met. Its
planning-relevant neighborhood can include:

- `canBePerformedBy` — the agent able to perform the Function;
- `hasTarget` — the Function target;
- `requiresCapability` — the contextual capability required by the Function;
- `hasPreconditionOn` and `hasEffectOn` — relevant qualities;
- `requiresAlignment`, `assertsAlignment`, and `negatesAlignment` — diagnostic constraints.

Belief Alignments are reified Diagnosis concepts. They identify the objects and qualities under
consideration through `concernsObject` and `concernsQuality`, and constrain values
through `hasBeliefAlignmentValue` or alignment-specific properties.

The currently supported alignments include `RegionGuardAlignment`,
`RegionChangeAlignment`, `QualityBindingAlignment`, and
`TripleAssertionAlignment` subtypes. A `RegionChangeAlignment` uses
`hasInitialValue` and `hasResultingValue` to describe a Region transition for the same
object quality. In an abstract action schema this means:

```text
precondition     object.quality = initial Region
negative effect  remove object.quality = initial Region
positive effect  add object.quality = resulting Region
```

`TripleAssertionAlignment` subtypes represent planning-relevant RDF assertions
without using RDF reification predicates in OWL restrictions. The subtype fixes
the predicate, while typed alignment relations identify the directional endpoints.
For `ConnectAssertionAlignment`, `concernsQuality` is the
`ReachabilityDisposition` subject, `concernsObject` is the `InteractingObject`
object, and the implicit predicate is `mc:connects`. The Function association gives
the assertion its polarity: `requiresAlignment` is a triple precondition,
`assertsAlignment` is an add effect, and `negatesAlignment` is a delete effect.
Thus PickGraspable negates the pattern
`?reachabilityDisposition mc:connects ?interactingObject` without modifying the
factual ABox during inference. The REST abstraction makes this implicit predicate
explicit in its JSON `triple` field.

`PlaceGraspable` applies the inverse manipulation transition. A navigation
location's `ReachabilityDisposition` must connect to an explicitly modeled
`ManipulationLocation`. The destination location's Pose Region becomes the
resulting Region of the placed object's Pose. Its schema negates the gripper/object
`QualityBindingAlignment` both as a precondition and a delete effect, asserts the Region change, and asserts
`?reachabilityDisposition mc:connects ?interactingObject` as planning
meta-knowledge. These inferred effects do not mutate the asserted ABox.

These are planning semantics only. Inference does **not** replace the current
`dul:hasRegion` value in the factual ABox.

The current `MoveTo` rule is part-aware. A `RobotEmbodiment` contains a
`RobotPart` (the Mobipick base) that plays the DUL role
`NavigationReferencePart` through `dul:hasRole`; that part's `Pose` is constrained
by the action schema. Keeping the functional role separate from physical parthood
allows another robot configuration to designate a different component without
changing the component taxonomy. Every directed
`NavigationLocation -> ReachabilityDisposition -> connects -> NavigationLocation`
path produces a contextual grounding. Its `RegionGuardAlignment` requires the
base Pose to have the source location's Region, while its
`RegionChangeAlignment` describes the transition from that source Region to the
destination Region.

`PickGraspable` applies the same role-filter pattern to manipulation. The physical
gripper is a `RobotPart` that plays `GraspingReferencePart` through `dul:hasRole`.
The production rule uses the `NavigationReferencePart` physical part's `Pose` for
the location precondition and `RegionGuardAlignment`, while it uses the
`GraspingReferencePart` physical part's `Pose` in the `QualityBindingAlignment`
with the grasped object. Alignment `concernsObject` links always refer to those
physical parts and the grasped object, never to role individuals.

`NavigationLocation` is an ontological subclass of `ManipulationLocation`: it
satisfies the same Pose, Orientation, and Containment constraints and adds a
`ReachabilityDisposition`. The reasoner may therefore classify it as both, but the
production rules use the intended operational type explicitly. `PickGraspable` is
grounded only from a `NavigationLocation` whose disposition `connects` an
`InteractingObject`. Dedicated `ManipulationLocation` individuals represent
candidate placement destinations consumed by `PlaceGraspable`; a directed
`NavigationLocation -> ReachabilityDisposition -> connects -> ManipulationLocation`
edge makes such a destination available.

### Numeric storage

`StoreGraspable` grounds a reachable container through a navigation location's
`ReachabilityDisposition`. Give the container a Pose and a Containment quality.
The Containment quality links to two `NumericCapacityRegion` individuals through
`hasEmptyCapacityRegion` and `hasFullCapacityRegion`. Both have the same
`hasCapacityMax`. Their `hasCapacity` values are the maximum and zero,
respectively. The factual Containment region is described separately by
`dul:hasRegion`. Give each candidate object a numeric `hasStorageDemand` in the
same units as capacity.

Store requires a positive demand no greater than the available capacity, a
grasp binding, and the robot's navigation pose. It releases the grasp, binds the
object Pose to the container Pose, and reduces available capacity by the
object's demand. The rule grounds this subtraction over the named capacity
regions: the profile's empty and full endpoints and any intermediate regions
listed with `exp:capacityState` on the Containment quality. Supply each
intermediate level your scenario may reach.
The abstraction endpoint exposes the demand checks in `numericConstraints`
and the required capacity region and transition in `alignmentConstraints`.
Grounding details include the demand and capacity literals.

**Capacity changes are planning projections.** Jena describes the possible
transition with `hasInitialValue` and `hasResultingValue` on an inferred
alignment. It leaves the asserted `dul:hasRegion` of the Containment quality
and the asserted `mc:hasCapacity` values intact. For a box whose asserted
capacity is 2, the inferred `2 → 1 → 0` chain gives a planner two compatible
steps. The asserted capacity stays at 2 through reasoning, schema export, and
offline plan generation. An execution or observation integration would have to
record actual state changes separately.

The bundled capacity-1 scenario excludes the drill from Store because its demand
is 2. The capacity-2 scenario includes it. Both support Pick and Place for the drill.

## From knowledge to action schemas

The abstraction pipeline is:

```text
Function ontology type
  -> inferred grounded Function individuals
  -> typed relational signatures
  -> Belief Alignment/Diagnosis constraints
  -> contextual action schemas
```

Schemas are not grouped by Function type alone. The abstraction also considers the
planning-relevant roles, the most specific useful types of their participants, and
the Belief Alignment structure. Consequently, two `MoveTo` individuals with equivalent
structure but different resource identities collapse into one schema, while two
`MoveTo` individuals with different typed structures remain separate schemas.

Within each grounding, the same RDF resource always maps to the same abstract
variable. For example, a `Pose` used by `hasPreconditionOn`, `hasEffectOn`, and
`concernsQuality` is represented by one shared variable. Schema output and signature
identifiers are deterministic for the same inferred model and do not depend on Jena
iteration order or temporary blank-node labels.

## Software architecture

```text
Browser / REST client
        |
MetacognitionRestController
        |
        +-- KnowledgeAbstractionService
        |       |
        |       +-- ContextReasonerService.readInferredModel(...)
        |
        +-- KnowledgeEditingService
        |       |
        |       +-- ContextReasonerService.readRawModel/writeRawModel
        |
        +-- ContextReasonerService.select(...)
                |
        +-------+--------+
        |                |
 SemanticModel      RuleReasoner
  raw Jena Model    inferred Jena InfModel
        |                |
        +-- OWL/RDF -----+-- Jena rules
```

The main responsibilities are:

- `SemanticModel` loads and updates the raw Jena `Model` containing the ontology and
  factual ABox.
- `RuleReasoner` attaches Jena's `GenericRuleReasoner` in hybrid mode and maintains
  the inferred `InfModel`. It includes RDFS reasoning through the rules file.
- `ContextReasonerService` is the application-level knowledge service. It owns the
  raw/inferred models, protects access with read/write transactions, refreshes
  inference at the intended lifecycle points, and exposes detached SPARQL results.
- `KnowledgeAbstractionService` reads the current inferred model through
  `ContextReasonerService`; it never creates a second reasoner or changes triples.
- `KnowledgeEditingService` exposes only the labeled, connected scenario ABox subgraph,
  validates RDF terms, and keeps ontology vocabulary resources out of the editable
  subject set. ABox mutations mark inference as stale until explicitly refreshed.
- `MetacognitionRestController` is a thin HTTP layer returning explicit DTO records,
  never raw Jena objects.
- The web interface loads scenarios, runs SPARQL SELECT queries, and inspects
  schemas and asserted entities. Controlled edits to asserted triples are
  available through the REST API.

## Technology

- Java 17
- Spring Boot 4.0.5 and Spring Web MVC
- Apache Jena 5.1.0 (`Model`, `InfModel`, SPARQL, RDFS, and production rules)
- Jackson JSON serialization
- Maven
- JUnit 5, AssertJ, and Spring MockMvc for tests
- Dependency-free HTML, CSS, JavaScript, and SVG for the web interfaces

The Maven model also declares DL4J/ND4J and extJWNL dependencies for broader
cognitive experimentation; the context-reasoning and abstraction path documented
here does not currently use them.

## Repository layout and intended use

```text
MetaCognition/
|-- onto/
|   |-- mc_v0.4.rdf              # current ontology and example/asserted knowledge
|   |-- mc_v0.3.rdf              # earlier ontology version
|   |-- cognition.rules          # Jena inference/production rules
|   `-- catalog-v001.xml         # ontology import/catalog resolution
|-- ContextReasoner/
|   |-- README.md                # this guide
|   `-- mc/                      # Spring Boot Maven application
|       |-- pom.xml
|       `-- src/
|           |-- main/java/.../mc/
|           |   |-- api/         # controllers and JSON request/response DTOs
|           |   |-- semantics/   # Jena model, vocabulary, and reasoner adapters
|           |   `-- service/     # application and abstraction services
|           |-- main/resources/
|           |   |-- application.properties
|           |   |-- onto -> repository-level onto/
|           |   `-- static/      # SPARQL and abstraction inspection pages
|           `-- test/java/...    # unit, REST, read-only, and integration tests
`-- model_generator/
    `-- src/sparql_client.py      # auxiliary Python SPARQL-client work
```

The `src/main/resources/onto` entry is a link to the repository-level `onto`
directory. Edit the authoritative files under `onto/`; do not maintain a second
copy inside the Java module.

Important Java files include:

- `ContextReasonerApplication.java` — Spring Boot entry point; `/` forwards to the
  SPARQL interface.
- `MetacognitionProperties.java` — binds the `mc.*` ontology and rule settings.
- `MetacognitionDictionary.java` — centralized ontology namespace constants.
- `KnowledgeGraph.java` — common Jena query operations.
- `SemanticModel.java` — raw model loading and domain assertion helpers.
- `RuleReasoner.java` — rule loading, inference-model construction, and refresh.
- `ContextReasonerService.java` — thread-safe application access to knowledge.
- `KnowledgeAbstractionService.java` — schema extraction and grounding inspection.
- `KnowledgeEditingService.java` — controlled asserted-ABox reads and writes.
- `KnowledgeEditorDtos.java` — explicit RDF term/triple editor JSON DTOs.
- `AbstractionResponse.java` and `SchemaGroundingsResponse.java` — public JSON DTOs.
- `MetacognitionRestController.java` — REST endpoints.

## Build and run

The manuscript source is `mc/src/main/resources/latex/main.tex`. To reproduce
its cognition experiment from the Maven module, run
`./mvnw -Dtest=CognitionEvaluationTests test`. The output is
`target/cognition-evaluation.csv`. The test also lists the locally declared
MC classes by theme and the object and datatype properties in
`target/cognition-ontology-inventory.csv`. The evaluation includes the three bundled ABoxes,
two capability ablations, and four cargo-scaling variants. Counts distinguish
input, asserted, and inferred RDF triples from Function, task, and goal
groundings and exported schemas.

Requirements:

- JDK 17 or newer;
- Maven 3.9 or the Maven wrapper supplied with the application; and
- a checkout that preserves the `src/main/resources/onto` link, or equivalent
  `mc.ontology-path` and `mc.rules-path` configuration.

From `ContextReasoner/mc`:

```bash
./mvnw test
./mvnw spring-boot:run
```

If the wrapper cannot be used, run the equivalent commands with `mvn`.
By default, the server listens on <http://localhost:8080>.

Configuration is in `src/main/resources/application.properties`:

```properties
mc.ontology-version=0.4
mc.ontology-path=src/main/resources/onto/mc_v#VER#.rdf
mc.ontology-format=RDF/XML
mc.rules-path=src/main/resources/onto/cognition.rules
```

`#VER#` in the ontology path is replaced with `mc.ontology-version` at startup.
Paths are currently filesystem paths, so launch the application from the Maven
module directory unless you supply absolute or otherwise valid replacement paths.

To build an executable JAR:

```bash
./mvnw package
java -jar target/mc-0.0.1-SNAPSHOT.jar
```

Because ontology and rule settings currently refer to external filesystem paths,
ensure those paths are available when starting the packaged application.

## Web interfaces

After starting the application:

- **SPARQL console** at `/sparql_gui.html`. Use a scenario's **Load** button to
  replace the active ABox and refresh inference. Each bundled scenario card
  describes its objects and expected results. SELECT queries use inferred
  knowledge by default. Choose raw mode to query the ontology and assertions.
- **Function inspection** at `/abstraction_inspection.html`. Select a Function schema to
  see its preconditions, effects, numeric constraints, and matching actions.
  Expand an action for its directed graph and RDF or JSON details. **Schema JSON**
  exposes the full signature. Refresh this page after changing scenarios.
- **Goals and tasks** at `/task_planning.html`. Browse production task schemas
  and groundings on the left and production goals on the right. The center
  shows a clickable decomposition graph. Select a goal, method, or primitive
  step in the graph to inspect its knowledge and JSON below it.
- **ABox Browser** at `/knowledge_editor.html`. Browse asserted entities using the
  picker or overview graph on the left. The right panel shows the selected
  entity's assertions and local graph, including qualities and regions. Select a
  graph edge or assertion to read its RDF terms. This tab is read-only for asserted
  triples and offers a separate **Refresh inference** button.

The inspection interface intentionally shows planning-relevant subgraphs and the
most specific useful types instead of serializing the complete inferred closure.

## REST API

### Goal and task reasoning

Open **Goals and tasks** at `/task_planning.html`, or read
`GET /metacognition/api/task-planning`. Load a scenario first. The tab lists
inferred ProductionTask and ProductionGoal schemas and individuals.
Selecting a grounding expands its required tasks, alternatives,
and ordered primitive steps.
The endpoint reads the same materialized inference as the function abstraction API.

- **AtomicPickPlace** links an ordered Pick and Place for the same object and
  robot, with a navigation path between the action regions.
- **CompoundPickPlace** links Pick and Store for the cargo to Place for the box.
  The box pickup is left to the planner, which can combine multiple Pick and
  Store steps for the same box before placing it, subject to the capacity transitions.
- **PickPlaceGraspable** is a choice among available methods for an object and destination.
  **ClearObject** requires one such task. **ClearTable** requires one task for
  every member of an explicitly declared, nonempty `exp:tableContents` RDF
  list. A missing method for any member prevents inference of that table goal.

The bundled MobiPick Turtle scenarios assert `exp:goalDestinationTable ex:table3`
on the scenario. The rule resolves that object to manipulation locations linked
by `exp:partOfTable` and uses only sites with applicable Place groundings.
`exp:initiallyAt` and `exp:partOfTable` identify each object's source table,
and `exp:tableContents` supplies the complete inventory for ClearTable. The
objects being moved are asserted `InteractingObject` individuals. A ClearTable
grounding reports its table in `sourceTable` and its object targets in
`deliveredObjects`. Constituent task and Function IDs identify inferred individuals.
Navigation can be checked for reachability when constructing methods. The planner
decides where to insert `MoveTo` actions in the resulting plan.

To supply a different destination, set `exp:goalDestinationTable` to the
requested object's URI in your active scenario ABox. For example, assert
`ex:request exp:goalDestinationTable ex:table1 .` and link an applicable site
using `ex:place1 exp:partOfTable ex:table1 .`. Keep only the desired destination
assertion if the request has a single destination. Sites can also be selected
explicitly through `exp:goalDestination`. The Java example uses that form and
has no complete table inventory.

The response lists schemas grouped by task/goal type and effective planning
method. Each grounding carries its target, destination, member IDs, and, for
methods, ordered function IDs. A schema's `requiredPlanning` reports the
strongest available method. Each grounding's `minimumPlanning` reports the
least expressive formalism needed by its candidate decomposition. PickPlaceGraspable
takes the minimum across alternatives, and ClearTable takes the maximum of
its required tasks' minima. The tab distinguishes classical planning with an
optional numeric method from a decomposition that requires numeric planning.
Blank-node identifiers refer to the current inference snapshot.

For HTN compilation, use `oneOf` as alternative methods, `sequence` as
ordered subtasks, and `allOf` as required tasks without a prescribed ordering.
Generate navigation subtasks between manipulation steps. The primitive
conditions and effects are available from the existing abstraction API.
For flat PDDL, compile the primitive actions and goal delivery conditions.
The compiler still needs to encode carrying a stored object with its container,
assign final pose or delivery predicates, and resolve shared resources across
table members. For example, a box moved by one method can affect a later
method. The API provides candidates and decomposition structure. Complete
PDDL/HDDL generation, planner execution, and global plan validation are outside
the current implementation.

The application API uses the `/metacognition/api` prefix and exchanges UTF-8 JSON
unless an endpoint explicitly says otherwise. The examples below assume
`BASE=http://localhost:8080/metacognition/api`.

```bash
export BASE=http://localhost:8080/metacognition/api
```

All application endpoints currently return HTTP 200 on success. Mutation endpoints
return a status document rather than HTTP 201/204.

### Endpoint summary

| Method | Canonical path | Purpose | Changes knowledge? |
|---|---|---|---|
| `GET` | `/knowledge/abox` | Read the editable asserted scenario graph | No |
| `GET` | `/knowledge/abox/entities` | List physical entities with display labels and asserted ontology types | No |
| `POST` | `/knowledge/abox/reset` | Restore the startup ontology, recreate the example ABox, and refresh inference | Yes |
| `GET` | `/knowledge/scenarios` | List available ABoxes and the active scenario | No |
| `POST` | `/knowledge/scenarios/{scenarioId}/load` | Replace the ABox with a selected scenario and refresh inference | Yes |
| `POST` | `/knowledge/triples` | Add one asserted ABox triple | Yes |
| `PUT` | `/knowledge/triples` | Replace one asserted ABox triple | Yes |
| `POST` | `/knowledge/triples/remove` | Remove one asserted ABox triple | Yes |
| `POST` | `/reasoning/refresh` | Rebind the Jena reasoner to the current asserted model | Inferred model only |
| `POST` | `/sparql/select` | Run a read-only SPARQL `SELECT` on raw or inferred knowledge | No ABox change |
| `GET` | `/abstraction` | Return contextual action schemas from current inferred knowledge | No |
| `GET` | `/abstraction/{signatureId}/groundings` | Inspect inferred Function individuals behind one schema | No |

For compatibility, `GET /knowledge/uc1` aliases `GET /knowledge/abox`, and
`POST /load/mobipick/uc1` aliases `POST /knowledge/abox/reset`. New integrations
should use the canonical ABox paths.

Spring Boot Actuator also exposes `GET /actuator` for endpoint discovery and
`GET /actuator/health` using its standard health JSON. The root path `/` is not an
API endpoint; it forwards browsers to `/sparql_gui.html`.

### Inference lifecycle

The raw model contains the ontology plus asserted ABox. The inferred model is the
Jena `InfModel` produced from that raw model and `onto/cognition.rules`.

- Adding, replacing, or removing a triple changes only the asserted model and
  returns `{"inferenceDirty":true}`.
- `POST /reasoning/refresh` explicitly rebinds the reasoner and returns
  `{"inferenceDirty":false}`.
- Resetting the example ABox also refreshes inference and clears the dirty state.
- `GET /abstraction` and the grounding-inspection endpoint read the currently
  materialized inference model; they do not silently refresh it.
- A SPARQL request with `"raw":false` rebinds inference before executing the query
  and therefore also clears the dirty state. A request with `"raw":true` does not.

For predictable batching, edit all required triples first, call the explicit
refresh endpoint once, and only then request abstractions or groundings.

### RDF JSON representation

Editor endpoints never serialize Jena objects. An RDF term has this shape:

```json
{
  "value": "_:example",
  "kind": "blankNode",
  "datatype": null,
  "language": null
}
```

`kind` is one of `uri`, `blankNode`, or `literal`. URI values, including predicate
values, must be absolute. Blank-node values may be written as `_:label` or `label`.
For literals, `datatype` and `language` are optional; do not set both. When changing
or removing an existing literal, copy its complete representation from the graph
response so the RDF statement matches exactly.

An RDF triple is represented as:

```json
{
  "subject": {
    "value": "_:object1",
    "kind": "blankNode",
    "datatype": null,
    "language": null
  },
  "predicate": "urn:example:inspectionStatus",
  "object": {
    "value": "checked",
    "kind": "literal",
    "datatype": "http://www.w3.org/2001/XMLSchema#string",
    "language": ""
  }
}
```

### Read the asserted ABox

```bash
curl -s "$BASE/knowledge/abox"
```

Example response fragment:

```json
{
  "triples": [
    {
      "subject": {
        "value": "_:b123",
        "kind": "blankNode",
        "datatype": null,
        "language": null
      },
      "predicate": "http://pst.istc.cnr.it/ontologies/2019/01/soho#hasLabel",
      "object": {
        "value": "milk_box",
        "kind": "literal",
        "datatype": "http://www.w3.org/2001/XMLSchema#string",
        "language": ""
      }
    }
  ],
  "resourceLabels": {
    "_:b123": "milk_box"
  },
  "inferenceDirty": false
}
```

`triples` contains statements whose subjects belong to the connected, labeled
scenario ABox. TBox resources may occur as objects of ABox assertions such as
`rdf:type`, but ontology axioms are not returned as editable triples.
`resourceLabels` maps RDF resource identifiers to concise display names for clients;
it does not rename or modify resources.

### Reset the example ABox

```bash
curl -i -X POST "$BASE/knowledge/abox/reset"
```

The response body is plain text:

```text
Ok
```

Reset is destructive with respect to current in-memory ABox edits. It restores the
raw model snapshot captured immediately after loading the ontology, recreates one
fresh Mobipick example ABox, and refreshes inference. Repeated calls do not
accumulate generated resources. In the example, the manipulation location is also
a navigation location: its `ReachabilityDisposition` uses `connects` for navigation
and interaction relations.

### Discover and load Turtle ABox scenarios

Every `.ttl` file under `onto/aboxes` is discovered as a scenario. Its filename
without `.ttl` is the stable API identifier. Adding a file and rebuilding or
restarting the application makes it appear automatically in the SPARQL console.

```bash
curl -s "$BASE/knowledge/scenarios"
```

Example response:

```json
{
  "scenarios": [
    {
      "id": "mobipick_baseline_part_aware",
      "label": "Mobipick Baseline Part Aware",
      "source": "classpath:onto/aboxes/mobipick_baseline_part_aware.ttl",
      "active": true
    }
  ],
  "activeScenario": "mobipick_baseline_part_aware"
}
```

Load or reset to a selected file:

```bash
curl -s -X POST \
  "$BASE/knowledge/scenarios/mobipick_baseline_part_aware/load"
```

The complete Turtle document is parsed before the current model changes. On
success, the raw model is reset to the ontology baseline, the selected ABox is
added, and inference is refreshed. Unknown or malformed scenarios return HTTP 400
and are never partially loaded. The Java-built example remains available using
scenario ID `programmatic-uc1`.

#### Bundled test scenarios

The three Turtle fixtures in [onto/aboxes](../onto/aboxes/) share one MobiPick
robot with four physical parts, three tables, four navigation locations, three
placement sites, and three graspable objects (drill, relay, and screwdriver).
The base and gripper are linked to their reference roles through `dul:hasRole`.
Navigation locations carry reachability dispositions whose `mc:connects` links
lead to other navigation locations, graspable objects, or placement sites.
Pose qualities link to symbolic regions that provide the values for guards and
effects. The two capacity scenarios add a reachable box typed as
`mc:InteractingObject`, with a numeric containment profile.

| Scenario ID | Expected reasoning after load |
| --- | --- |
| `programmatic-uc1` | Java-built example with four tables, five navigation locations, one placement site, and a milk box. Expect MoveTo candidates and Pick and Place for the milk box. |
| `mobipick_baseline_part_aware` | MoveTo for the 12 directed navigation links, Pick for reachable objects, and Place for reachable sites. No Store candidates. |
| `mobipick_box_capacity_1_part_aware` | MoveTo, Pick, and Place, plus one Store schema with two groundings (relay and screwdriver). Their demand is 1. The drill's demand is 2, so it remains a Pick and Place candidate only. |
| `mobipick_box_capacity_2_part_aware` | MoveTo, Pick, and Place, plus one Store schema with five groundings. Relay and screwdriver each support 2 → 1 and 1 → 0. The drill supports 2 → 0. |

Each Store grounding requires its initial capacity region. Steps can be combined
when the resulting region of one Store matches the initial region of the next.
Loading or inferring the scenario leaves the asserted poses, grasp state, and
capacity intact.

### Add an asserted triple

Use a subject identifier obtained from `GET /knowledge/abox`, or a new non-vocabulary
absolute URI. This example uses an existing blank node:

```bash
curl -s -X POST "$BASE/knowledge/triples" \
  -H 'Content-Type: application/json' \
  -d '{
    "triple": {
      "subject": {"value":"_:b123","kind":"blankNode","datatype":null,"language":null},
      "predicate": "urn:example:inspectionStatus",
      "object": {"value":"checked","kind":"literal","datatype":"http://www.w3.org/2001/XMLSchema#string","language":""}
    }
  }'
```

Response:

```json
{"inferenceDirty":true}
```

Ontology vocabulary resources cannot be edited as ABox subjects. The operation is
idempotent at RDF-model level: adding an already present statement does not create
a duplicate, although inference is still marked dirty.

### Replace an asserted triple

`previous` must exactly match an existing editable statement. `replacement` uses
the same RDF term format:

```bash
curl -s -X PUT "$BASE/knowledge/triples" \
  -H 'Content-Type: application/json' \
  -d '{
    "previous": {
      "subject": {"value":"_:b123","kind":"blankNode","datatype":null,"language":null},
      "predicate": "urn:example:inspectionStatus",
      "object": {"value":"checked","kind":"literal","datatype":"http://www.w3.org/2001/XMLSchema#string","language":""}
    },
    "replacement": {
      "subject": {"value":"_:b123","kind":"blankNode","datatype":null,"language":null},
      "predicate": "urn:example:inspectionStatus",
      "object": {"value":"approved","kind":"literal","datatype":"http://www.w3.org/2001/XMLSchema#string","language":""}
    }
  }'
```

Successful response: `{"inferenceDirty":true}`.

### Remove an asserted triple

Removal uses `POST` rather than `DELETE` because the exact RDF statement, including
literal metadata and blank-node identity, is supplied as a JSON request body:

```bash
curl -s -X POST "$BASE/knowledge/triples/remove" \
  -H 'Content-Type: application/json' \
  -d '{
    "triple": {
      "subject": {"value":"_:b123","kind":"blankNode","datatype":null,"language":null},
      "predicate": "urn:example:inspectionStatus",
      "object": {"value":"approved","kind":"literal","datatype":"http://www.w3.org/2001/XMLSchema#string","language":""}
    }
  }'
```

Successful response: `{"inferenceDirty":true}`. Removing or replacing a statement
outside the editable ABox returns HTTP 400.

### Refresh inference

```bash
curl -s -X POST "$BASE/reasoning/refresh"
```

Response:

```json
{"inferenceDirty":false}
```

This rebinds the existing Jena reasoner. It does not construct another model, edit
the ABox, or apply inferred action effects to current factual state.

### Query raw or inferred knowledge with SPARQL

```bash
curl -s -X POST "$BASE/sparql/select" \
  -H 'Content-Type: application/json' \
  -d '{
    "sparql": "SELECT ?function WHERE { ?function a <http://pst.istc.cnr.it/ontologies/2026/metacognition#MoveTo> } ORDER BY ?function",
    "raw": false
  }'
```

Only `SELECT` is accepted. `raw` is optional and defaults to `false`. Inferred
queries refresh/rebind inference first; raw queries read assertions without doing
so. The response follows the standard SPARQL Results JSON format:

```json
{
  "head": {"vars": ["function"]},
  "results": {
    "bindings": [
      {
        "function": {"type": "bnode", "value": "..."}
      }
    ]
  }
}
```

### Obtain contextual action schemas

```bash
curl -s "$BASE/abstraction"
```

This is read-only and does not refresh stale inference. Output is deterministic for
the same inferred model and sorted independently of Jena iteration order. Example:

```json
{
  "schemas": [
    {
      "functionType": "MoveTo",
      "functionTypeUri": "http://pst.istc.cnr.it/ontologies/2026/metacognition#MoveTo",
      "signatureId": "sha256:...",
      "groundingCount": 2,
      "parameters": [
        {
          "variable": "?embodiedAgent",
          "type": "EmbodiedAgent",
          "typeUri": "http://pst.istc.cnr.it/ontologies/2026/metacognition#EmbodiedAgent",
          "roles": ["canBePerformedBy"]
        }
      ],
      "alignmentConstraints": [
        {
          "association": "requiresAlignment",
          "alignmentType": "RegionGuardAlignment",
          "alignmentTypeUri": "http://pst.istc.cnr.it/ontologies/2026/metacognition#RegionGuardAlignment",
          "objects": ["?navigationReferencePart"],
          "qualities": ["?pose"],
          "values": ["?sourceDiscretePoseRegion"],
          "initialValues": [],
          "resultingValues": []
        },
        {
          "association": "assertsAlignment",
          "alignmentType": "RegionChangeAlignment",
          "alignmentTypeUri": "http://pst.istc.cnr.it/ontologies/2026/metacognition#RegionChangeAlignment",
          "objects": ["?navigationReferencePart"],
          "qualities": ["?pose"],
          "values": [],
          "initialValues": ["?sourceDiscretePoseRegion"],
          "resultingValues": ["?resultingDiscretePoseRegion"]
        }
      ],
      "preconditions": [
        {"object":"?navigationReferencePart","quality":"?pose","value":"?sourceDiscretePoseRegion"}
      ],
      "positiveEffects": [
        {"object":"?navigationReferencePart","quality":"?pose","value":"?resultingDiscretePoseRegion"}
      ],
      "negativeEffects": [
        {"object":"?navigationReferencePart","quality":"?pose","value":"?sourceDiscretePoseRegion"}
      ]
    }
  ]
}
```

Schemas are grouped by typed relational and alignment structure, not Function type
alone. `signatureId` is deterministic and is the key used by the grounding endpoint.

Read `alignmentConstraints` for relational conditions and effects. The
`association` distinguishes required, added, and removed alignments. The
`preconditions`, `positiveEffects`, and `negativeEffects` arrays summarize
scalar state conditions. For Store, `numericConstraints` exposes the demand
comparisons using schema variables and numeric RDF property URIs.

### Inspect the groundings of one schema

Use a signature returned by `/abstraction`:

```bash
curl -s "$BASE/abstraction/sha256:.../groundings"
```

Example response shape:

```json
{
  "schema": {"functionType":"MoveTo","signatureId":"sha256:..."},
  "groundings": [
    {
      "id": "_:ruleGeneratedFunction",
      "kind": "blankNode",
      "triples": [
        {
          "subject": "_:ruleGeneratedFunction",
          "predicate": "hasTarget",
          "predicateUri": "http://pst.istc.cnr.it/ontologies/2019/01/soho#hasTarget",
          "object": "_:robotEmbodiment",
          "objectKind": "blankNode"
        }
      ]
    }
  ]
}
```

The actual `schema` object is complete and has the same structure returned by
`/abstraction`. Grounding triples are a concise planning-relevant inferred subgraph,
not the complete RDFS closure. Rule-created resources may be blank nodes. An unknown
signature returns HTTP 400.

### Validation errors

Domain validation errors return HTTP 400 with a JSON body:

```json
{"message":"The predicate must be an absolute URI"}
```

Examples include a missing triple, a non-`SELECT` SPARQL query, an unknown schema
signature, an invalid URI, or attempting to replace/remove a statement outside the
editable ABox. Framework-level errors such as malformed JSON use Spring Boot's
standard error response.

## Integration and usage

### Planning compilation inputs

| API | Extracted knowledge |
| --- | --- |
| `GET /knowledge/abox` | Asserted entities, RDF triples, and display labels for the initial planning state and scenario configuration. |
| `GET /knowledge/abox/entities` | Physical object inventory with RDF IDs, display labels, and asserted type IRIs. |
| `GET /abstraction` | Abstract primitive action schemas with typed roles, alignment constraints, state conditions and effects, and numeric Store checks. |
| `GET /abstraction/{signatureId}/groundings` | Function individuals implementing a primitive schema, with RDF participants and values. Place groundings also expose the placement site and destination object when the scenario links them. |
| `GET /task-planning` | ProductionGoals and task/method schemas, their groundings, source and destination objects, placement sites, planning formalisms, constituent IDs, and ordered primitive Function IDs. `entityLabels` supplies RDF labels when available, keyed by resource ID. |
| `POST /sparql/select` | Additional asserted or inferred facts, including relations and types needed by a particular compiler. |

#### Export the planning inputs

With the desired scenario loaded and inference refreshed, save the asserted graph, entity inventory, and inference exports. This example uses `curl` and `jq`.

```bash
set -euo pipefail
BASE=http://localhost:8080/metacognition/api
mkdir -p planning-export/groundings
curl -fsS "$BASE/knowledge/abox" -o planning-export/abox.json
curl -fsS "$BASE/knowledge/abox/entities" -o planning-export/entities.json
curl -fsS "$BASE/abstraction" -o planning-export/actions.json
curl -fsS "$BASE/task-planning" -o planning-export/tasks-and-goals.json
jq -r '.schemas[].signatureId' planning-export/actions.json |
  while IFS= read -r signature; do
    curl -fsS "$BASE/abstraction/$signature/groundings" \
      -o "planning-export/groundings/${signature#sha256:}.json"
  done
```

Keep the scenario and inference fixed while exporting. If `abox.json` reports
`inferenceDirty: true`, refresh inference before re-exporting. Join each
method step's `function` ID to a `groundings[].id` in the primitive grounding
files. Join task and goal `constituents` to grounding IDs in
`tasks-and-goals.json`. IDs for rule-created individuals may change after
inference refresh or reload. Each HTTP response is a read of the current
model, so coordinate writers if exporting from a shared instance.

#### PDDL domain and problem compilation

1. **Domain.** Map each Function schema's typed parameters and shared variable
   identities to an operator signature. Use alignment polarity to build
   preconditions and add/delete effects. The scalar condition arrays are
   projections of the alignments, so merge them without emitting duplicate
   effects. Compile grasp and containment bindings into predicates and encode
   how a contained object travels with its box.
2. **Problem.** Use the asserted ABox for objects, initial poses, reachability,
   and capacity. For each container, follow its Containment quality's asserted
   `dul:hasRegion` to `mc:hasCapacity` to initialize available capacity.
   Choose a ProductionGoal grounding and translate its `deliveredObjects`,
   destination, and placement site into the goal conditions. In a box-assisted
   plan a compiler-defined delivery predicate can also hold when an object
   is inside a box delivered to that destination.
3. **Numeric Store.** A numeric compiler can use fluents such as
   `(available-capacity ?box)` and `(storage-demand ?cargo)`. The fragments
   below are part of the Store operator. The full operator also needs the
   robot-region and grasp preconditions and the storage effects. For a
   finite-state compilation, an alternative is to encode each exported
   capacity transition with predicates for its initial and resulting regions.

```lisp
; Numeric precondition
(>= (available-capacity ?box) (storage-demand ?cargo))
; Numeric effect
(decrease (available-capacity ?box) (storage-demand ?cargo))
```

Use the grounded alternatives for admissible bindings and decomposition hints.
A flat PDDL planner chooses when to insert `MoveTo` and pick up a loaded box.
The API exports JSON inputs for a compiler. PDDL files and validated plans
require an external compiler and planner.

#### HTN and timeline compilation

For HTN, use `sequence` as ordered subtasks, `oneOf` as alternative methods,
and `allOf` as required tasks without a fixed ordering. Treat the compound
method as a partial decomposition. The planner can add compatible Store steps
and the box pickup before Place.

For a timeline planner, map pose, grasp binding, containment binding, and
available capacity to state variables. A grounded alignment supplies state
conditions and possible transitions. Use task order and shared bindings to
derive precedence and synchronization constraints. Supply durations, resource
exclusivity, and temporal synchronization policies from the target planner's
domain. The export currently supplies no durations or native timeline files.

#### Behavior tree compilation

The decomposition also provides input for a behavior tree compiler. An ordered
method maps to a Sequence of primitive actions. A PickPlaceGraspable choice can map to
a Fallback with a guard on each method, such as a capacity check before the
Store branch. For ClearTable, choose a feasible ordering for all required
tasks before building a Sequence, or parallelize only after checking resource
independence.

A runtime tree additionally needs robot action adapters, live condition checks,
navigation between steps, and recovery after partial execution. In particular,
a fallback after a failed Store must account for whether the robot is still
holding the item or the item is already in the box. Classical and numeric
planning describe the formalism used to select a plan. The behavior tree
describes how to supervise execution. The API supplies the decomposition and
bindings for a compiler. It currently exports neither a behavior tree nor
runtime recovery behavior.

### Typical external-client workflow

1. List scenarios with `GET /knowledge/scenarios` and load one with
   `POST /knowledge/scenarios/{scenarioId}/load`. Loading refreshes inference.
2. Read `GET /knowledge/abox` for the asserted scenario triples and display
   labels, or use `POST /sparql/select` to query entities by type and relation.
3. Read `GET /abstraction` for inferred schemas and their grounding counts.
   Then request `GET /abstraction/{signatureId}/groundings` for the matching
   Function individuals and their planning-relevant triples.
4. If you edit asserted triples through the REST API, call
   `POST /reasoning/refresh` before reading schemas again.

### Find known and inferred entities

Use `GET /metacognition/api/knowledge/abox/entities` to list the physical
entities in the active asserted ABox.

```bash
curl -fsS "$BASE/knowledge/abox/entities"
```

Example response fragment from the baseline scenario:

```json
{
  "entities": [
    {
      "id": "http://pst.istc.cnr.it/ontologies/2026/mobipick-abox#relay1",
      "label": "relay1",
      "types": [
        "http://pst.istc.cnr.it/ontologies/2026/metacognition#InteractingObject"
      ]
    }
  ]
}
```

Use `id` to join to task and Function groundings, `label` for display, and
`types` for asserted type memberships. The inventory follows the ABox
Browser's selection of physical types and labeled scenario entities.
Use `GET /knowledge/abox` for the RDF relations that define the initial
planning state. The Function schema parameter types and ontology hierarchy
inform the planning domain's type declarations.

For custom filters or inferred classifications, use `POST /sparql/select`.
The example below uses `raw: true` to select explicitly asserted
`InteractingObject` individuals, including the box in the capacity scenarios.

```bash
curl -s -X POST "$BASE/sparql/select" \
  -H 'Content-Type: application/json' \
  --data-binary @- <<'JSON'
{
  "raw": true,
  "sparql": "PREFIX mc: <http://pst.istc.cnr.it/ontologies/2026/metacognition#> PREFIX soho: <http://pst.istc.cnr.it/ontologies/2019/01/soho#> SELECT DISTINCT ?entity ?label WHERE { ?entity a mc:InteractingObject . OPTIONAL { ?entity soho:hasLabel ?label } } ORDER BY ?entity"
}
JSON
```

Set `raw` to `false` to include reasoner deductions. To find the object targeted
by each inferred Store Function, use `raw: false` with
`SELECT ?action ?entity WHERE { ?action a mc:StoreGraspable ; soho:hasTarget ?entity }`
and the same PREFIX declarations. SPARQL returns grounded individuals. The
abstraction API groups those individuals into schemas and preserves access to
each one through its grounding endpoint.

### Minimal JavaScript integration

```javascript
const api = "http://localhost:8080/metacognition/api";

await fetch(`${api}/knowledge/abox/reset`, { method: "POST" });

const graph = await fetch(`${api}/knowledge/abox`).then(response => response.json());
console.log(graph.triples, graph.resourceLabels, graph.inferenceDirty);

// After any ABox mutation:
await fetch(`${api}/reasoning/refresh`, { method: "POST" });

const abstraction = await fetch(`${api}/abstraction`).then(response => response.json());
for (const schema of abstraction.schemas) {
  console.log(schema.functionType, schema.signatureId, schema.groundingCount);
}
```

### Deployment and integration constraints

- Knowledge is in-memory. Restarting the process discards editor changes.
- Resetting the example ABox deliberately discards current in-memory ABox changes.
- Blank-node identifiers are valid only for the current model instance. Re-read the
  ABox after a reset or application restart rather than caching them permanently.
- There is no authentication, authorization, CORS policy, persistence layer, or
  multi-user conflict control in the current application. Use a trusted network or
  place the service behind an appropriate gateway before remote deployment.
- The API is intended for controlled scenario editing, reasoning inspection, and
  planning-model generation. It is not a general unrestricted RDF store.
- No endpoint executes robot Functions or applies schema effects to factual state.

## Extending cognitive functionality

The safest extension workflow is ontology first, rule second, abstraction third.

### 1. Extend the ontology

Add or refine Function, Belief Alignment/Diagnosis, Quality, Region, capability, and role
definitions in the current `onto/mc_v*.rdf` file. Reuse existing ontology namespaces
and properties where their semantics apply. Update `MetacognitionDictionary` when a
new namespace is introduced or Java code genuinely needs a new constant.

Keep these levels separate:

- the TBox defines intensional concepts and restrictions;
- the asserted ABox describes the current world and robot state;
- production-rule conclusions describe feasible Function meta-knowledge;
- action-schema effects describe possible state transitions, not current facts.

### 2. Add or revise Jena rules

Rules belong in `onto/cognition.rules`. Their antecedents inspect the current ABox;
their conclusions may create contextual Function and Belief Alignment resources. Rule-created
resources may use `makeTemp`, because the abstraction groups them structurally.
This is the single production-rule source loaded by `RuleReasoner`, through the
`mc.rules-path` setting and the `src/main/resources/onto` link. In particular,
The `rule-moveto`, `rule-pickgraspable`, `rule-placegraspable`, and
`rule-storegraspable` rules are defined there. Scenario loaders supply the
assertions and Jena generates the Function individuals. Application startup fails
if the configured rule file is missing or empty.

A change alignment should connect all identities needed by the schema rather than rely
on Java-side intuition. For `RegionChangeAlignment`, provide:

```text
Function -> Belief Alignment
Belief Alignment -> concernsObject -> object
Belief Alignment -> concernsQuality -> quality
Belief Alignment -> hasInitialValue -> initial Region
Belief Alignment -> hasResultingValue -> resulting Region
```

Do not write a rule that directly applies the resulting Region to the current
quality merely to express an action effect.

### 3. Extend abstraction deliberately

If a new Belief Alignment subtype has different transition semantics, update
`KnowledgeAbstractionService` explicitly. Keep graph traversal out of controllers,
reuse `ContextReasonerService.readInferredModel`, preserve grounded-resource identity
when assigning variables, filter overly generic inferred types consistently, and
sort every public collection used by schema signatures.

Do not create another Jena model or reasoner in the REST layer. Do not expose Jena
`Resource`, `Model`, `Statement`, iterators, or result sets through Jackson; extend
the API records instead.

### 4. Update inspection and tests

Update `abstraction_inspection.html` when a new semantic construct needs a concise
visual representation. Keep that page read-only and derive its content from the
API. Use `knowledge_editor.html` to inspect the asserted scenario.

At minimum, add tests for:

- multiple identity-distinct groundings collapsing into one structural schema;
- different structures of the same Function type producing different schemas;
- identity reuse across Function and Belief Alignment roles;
- the new alignment's precondition/effect mapping;
- deterministic output;
- read-only abstraction behavior;
- REST response compatibility; and
- integration with the actual ontology and production-rule files.

Run `./mvnw test` and `./mvnw package` before committing ontology/rule or Java
changes together.

## Current boundaries

- The model is in-memory; persistence and a general external ABox ingestion API are
  not currently provided.
- The public SPARQL endpoint is intentionally read-only and accepts only `SELECT`;
  asserted triple changes use the dedicated ABox REST endpoints.
- The abstraction supports the planning-relevant Function and Belief Alignment relations
  implemented by the current ontology. New semantic patterns should be added
  explicitly rather than inferred heuristically.
- The application currently has no authentication layer; deploy it behind suitable
  access controls if it is exposed beyond a trusted development environment.
