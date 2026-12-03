package it.cnr.istc.pst.mc.semantics;

import java.io.FileInputStream;
import java.io.InputStream;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 
 */
public class SemanticModel extends KnowledgeGraph<Model> {

    private static final Logger log = LoggerFactory.getLogger(SemanticModel.class);

    /**
     * Create a model by loading the TRIFFID ontology
     * 
     * @param ontoFile
     * @param ontoVersion
     * @param ontoFormat
     */
    public SemanticModel(String ontoFile, String ontoVersion, String ontoFormat) {
        super();
   
        // get ontology file
        String file = ontoFile.replace("#VER#", ontoVersion);
        log.info("Loading ontology file: {}", file);
        // parse model from file
        try (InputStream in = new FileInputStream(file)) {
            // create the raw knowledge graph
            this.model = ModelFactory.createDefaultModel();

            // read the model
            this.model.read(
                in, 
                MetacognitionDictionary.NS.getUri(),
                ontoFormat);

        } catch (Exception e) {
            throw new RuntimeException("Failed to load OWL file: " + file, e);
        }
    }

    /**
     * Create a model by loading an OWL file serialized in the specified format. 
     * 
     * See Apache Jena documentation for a full list of supported formats: https://jena.apache.org/documentation/io/rdf-input.html
     * 
     * @param owlFilePath - path to the knowledge file serilaized in the specified format
     * @param format - serialization format of the OWL file (e.g., "RDF/XML", "TURTLE", "JSON-LD", etc.)
     */
    public SemanticModel(String owlFilePath, String format) {
        // parse model from RDF/XML file
        try (InputStream in = new FileInputStream(owlFilePath)) {
            this.model = ModelFactory.createDefaultModel();
            this.model.read(in, null, format);
        } catch (Exception e) {
            throw new RuntimeException("Failed to load OWL file: " + owlFilePath, e);
        }
    }

    /**
     * Get the underlying Jena Model representing the TRIFFID ontology.
     * 
     * This method allows access to the raw Jena Model for advanced operations, querying, or reasoning that may not be directly supported by the SemanticModel class. Users can use this model to perform SPARQL queries, apply additional reasoning, or manipulate the ontology as needed.
     * 
     * @return
     */
    public Model getModel() {
        return model;
    }

     /**
     * 
     * @param classUri
     * @return
     */
    public Resource assertResourceOfType(String classUri) {

        // retrieve resource class
        Resource type = this.model.getResource(classUri);
        if (type == null) {
            throw new RuntimeException("Unknown class with URI \"" + classUri + "\". Check the ontology model.");
        }

        // create resource
        Resource res = this.model.createResource(type);
        return res;
    }

    /**
     * 
     * @param subject
     * @param propertyUri
     * @param object
     */
    public void assertProperty(Resource subject, String propertyUri, Resource object) {
        // check if property exists
        Property prop = this.model.getProperty(propertyUri);
        // check if exists
        if (prop == null) {
            throw new RuntimeException("Property \"" + propertyUri + "\" not found. Check the ontology model.");
        }

        // add property to resource
        subject.addProperty(
            prop, 
            object);
    }

    /**
     * 
     * @param subject
     * @param propertyUri
     * @param literal
     */
    public void assertDataProperty(Resource subject, String propertyUri, String literal) {
        // check if property exists
        Property prop = this.model.getProperty(propertyUri);
        // check if exists
        if (prop == null) {
            throw new RuntimeException("Property \"" + propertyUri + "\" not found. Check the ontology model.");
        }

        // add property to resource
        subject.addLiteral(
            prop, 
            literal);
    }

    /**
     * 
     * @param subject
     * @param propertyUri
     * @param data
     */
    public void assertDataProperty(Resource subject, String propertyUri, double data) {
        // check if property exists
        Property prop = this.model.getProperty(propertyUri);
        // check if exists
        if (prop == null) {
            throw new RuntimeException("Property \"" + propertyUri + "\" not found. Check the ontology model.");
        }

        // add property to resource
        subject.addLiteral(
            prop, 
            data);
    }

    /**
     * Create the subgraph describing the structure of the mobipick embodiment.
     * 
     * The method returns the resource created into the knowledge graph
     */
    public Resource assertMobipickEmbodiment() {

        // create robot part - base
        Resource rBase = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "RobotPart");
        Resource navigationReferenceRole = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "NavigationReferencePart");
        this.assertProperty(
            rBase,
            MetacognitionDictionary.NS_DUL.getUri() + "hasRole",
            navigationReferenceRole);

        // create pose quality of the robot base
        Resource rBasePose = this.assertDiscretePose(
            new double[] {  // base home
                20.50,
                15.20,
                0.0
            });

        // create orientation quality of the robot base
        Resource rBaseOrientation = this.assertDiscreteOrientation(
            new double[] {  // default orientation
                0.0,
                0.0,
                1.0,
                0.0
            });
        
        // create navigation capability 
        Resource rBaseCap1 = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "NavigationCapability"
        );
        
        // assert part's capabilities
        this.assertProperty(
            rBase, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", 
            rBaseCap1);

        // assert part's quality 
        this.assertProperty(
            rBase,
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality",
            rBasePose);

        // assert part's quality 
        this.assertProperty(
            rBase,
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality",
            rBaseOrientation);
 
        // assert data property
        this.assertDataProperty(
            rBase, 
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", 
            "mobipick_base");


        // create robot part - camera
        Resource rCamera = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "RobotPart"
        ); 
        
        // create object detection capability
        Resource rCameraCap1 = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "ObjectDetection"
        ); 

        // assert part's capabilities
        this.assertProperty(
            rCamera  , 
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", 
            rCameraCap1);

        this.assertDataProperty(
            rCamera, 
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", 
            "mobipick_camera");

        // create robot part - arm
        Resource rArm = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "RobotPart"
        );

        // create the physical gripper and assign its functional grasping role
        Resource rGripper = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "RobotPart"
        );
        Resource graspingReferenceRole = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "GraspingReferencePart"
        );
        this.assertProperty(
            rGripper,
            MetacognitionDictionary.NS_DUL.getUri() + "hasRole",
            graspingReferenceRole);

        Resource gripperPose = this.assertDiscretePose(
            new double[] { 20.50, 15.20, 0.0 });
        this.assertProperty(
            rGripper,
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality",
            gripperPose);

        Resource graspCapability = this.assertResourceOfType(
            MetacognitionDictionary.NS_SOHO.getUri() + "GraspObjectCapability"
        );
        this.assertProperty(
            rGripper,
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality",
            graspCapability);
    
        // assert part relation
        this.assertProperty(
            rArm, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasPart", 
            rCamera);
        this.assertProperty(
            rArm,
            MetacognitionDictionary.NS_DUL.getUri() + "hasPart",
            rGripper);

        this.assertDataProperty(
            rGripper,
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel",
            "mobipick_gripper");

        this.assertDataProperty(
            rArm, 
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", 
            "mobipick_arm");

        // create robot embodiment
        Resource rEmbo = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "RobotEmbodiment"
        );
        
        // assert embodiment structure
        this.assertProperty(
            rEmbo, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasPart", 
            rBase);
        
        this.assertProperty(
            rEmbo, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasPart", 
            rArm);

        this.assertDataProperty(
            rEmbo, 
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", 
            "mobipick_embodiment");

        // create embodied agent
        Resource agent = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "EmbodiedAgent"
        );
        // assert embodiment constituent
        this.assertProperty(
            agent, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasConstituent", 
            rEmbo);

        this.assertDataProperty(
            agent, 
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", 
            "mobipick");

        // return the resource describing the agent
        return agent;
    }


    /**
     * 
     * @param coordinates
     * @return
     */
    public Resource assertDiscretePose(double[] coordinates) {

        // check coordinates
        if (coordinates == null || coordinates.length < 3) {
            throw new RuntimeException("Missing coordinate data for mc:Pose");
        }

    
        // create pose region
        Resource poseRegion = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "DiscretePoseRegion"
        );

        // assert pose data
        this.assertDataProperty(
            poseRegion, 
            MetacognitionDictionary.NS.getUri() + "hasCoordinateX", 
            coordinates[0]);

        this.assertDataProperty(
            poseRegion, 
            MetacognitionDictionary.NS.getUri() + "hasCoordinateY", 
            coordinates[1]);

        this.assertDataProperty(
            poseRegion, 
            MetacognitionDictionary.NS.getUri() + "hasCoordinateZ", 
            coordinates[2]);

        // create pose resource
        Resource pose = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "Pose"
        );

        // associate pose with region
        this.assertProperty(
            pose, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasRegion", 
            poseRegion);

        // return created pose 
        return pose;
    }

    /**
     * 
     * @param coordinates
     * @return
     */
    public Resource assertDiscreteOrientation(double[] coordinates) {

        // check coordinates
        if (coordinates == null || coordinates.length < 4) {
            throw new RuntimeException("Missing coordinate data for mc:Orientation");
        }

        // create orientation region
        Resource oriRegion = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "DiscreteOrientationRegion"
        );

        // assert pose data
        this.assertDataProperty(
            oriRegion, 
            MetacognitionDictionary.NS.getUri() + "hasCoordinateX", 
            coordinates[0]);

        this.assertDataProperty(
            oriRegion, 
            MetacognitionDictionary.NS.getUri() + "hasCoordinateY", 
            coordinates[1]);

        this.assertDataProperty(
            oriRegion, 
            MetacognitionDictionary.NS.getUri() + "hasCoordinateZ", 
            coordinates[2]);

        this.assertDataProperty(
            oriRegion, 
            MetacognitionDictionary.NS.getUri() + "hasCoordinateW", 
            coordinates[3]);

        // create orientation resource
        Resource ori = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "Orientation"
        );

        // associate pose with region
        this.assertProperty(
            ori, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasRegion", 
            oriRegion);

        // return created pose 
        return ori;
    }

    /**
     * 
     * @param label
     * @param pData
     * @param oData
     * @return
     */
    public Resource assertStaticObject(String label, double[] pData, double[] oData) {

        // create pose
        Resource pose = this.assertDiscretePose(pData);
        // create orientation resource
        Resource ori = this.assertDiscreteOrientation(oData);


        // assert static object resource
        Resource obj = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "EnvironmentObject"
        );

        // assert the object's qualities
        this.assertProperty(
            obj, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", 
            pose);

        this.assertProperty(
            obj, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", 
            ori);

        this.assertDataProperty(
            obj, 
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", 
            label);

        // return object
        return obj;
    }

    /** Creates an object that can participate in manipulation Functions. */
    public Resource assertInteractingObject(String label, double[] pData, double[] oData) {
        Resource pose = this.assertDiscretePose(pData);
        Resource orientation = this.assertDiscreteOrientation(oData);
        Resource object = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "InteractingObject");
        this.assertProperty(object, MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", pose);
        this.assertProperty(object, MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", orientation);
        this.assertDataProperty(object, MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", label);
        return object;
    }

    /**
     * States that an interacting object is reachable from a location. The
     * disposition belongs to the location and connects it to the object.
     */
    public Resource assertReachability(Resource location, Resource interactingObject) {
        Resource reachability = this.getOrCreateReachabilityDisposition(location);
        this.assertProperty(reachability, MetacognitionDictionary.NS.getUri() + "connects", interactingObject);
        return reachability;
    }

    /** Adds a directed navigation connection without changing either location's Pose. */
    public Resource assertNavigationConnection(Resource source, Resource destination) {
        Resource reachability = this.getOrCreateReachabilityDisposition(source);
        this.assertProperty(reachability, MetacognitionDictionary.NS.getUri() + "connects", destination);
        return reachability;
    }

    private Resource getOrCreateReachabilityDisposition(Resource location) {
        Property hasQuality = this.model.getProperty(MetacognitionDictionary.NS_DUL.getUri() + "hasQuality");
        Resource dispositionType = this.model.getResource(
            MetacognitionDictionary.NS.getUri() + "ReachabilityDisposition");
        Property rdfType = this.model.getProperty(MetacognitionDictionary.NS_RDF.getUri() + "type");
        var qualities = location.listProperties(hasQuality);
        try {
            while (qualities.hasNext()) {
                var node = qualities.nextStatement().getObject();
                if (node.isResource() && this.model.contains(node.asResource(), rdfType, dispositionType)) {
                    return node.asResource();
                }
            }
        } finally {
            qualities.close();
        }

        Resource reachability = this.assertResourceOfType(dispositionType.getURI());
        this.assertProperty(location, hasQuality.getURI(), reachability);
        return reachability;
    }

    /**
     * 
     * @param label
     * @param pData
     * @param oData
     * @return
     */
    public Resource assertEnvironmentLocation(String label, double[] pData, double[] oData) {

        // create pose
        Resource pose = this.assertDiscretePose(pData);
        // create orientation
        Resource orientation = this.assertDiscreteOrientation(oData);

        // create the directed-connectivity disposition used by navigation rules
        Resource disp = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "ReachabilityDisposition"
        );

        // assert environment location 
        Resource loc = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "NavigationLocation"
        );

        // assert the location's qualities
        this.assertProperty(
            loc, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", 
            pose);

        this.assertProperty(
            loc, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", 
            orientation);

        this.assertProperty(
            loc, 
            MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", 
            disp);

        this.assertDataProperty(
            loc, 
            MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", 
            label);

        // return location
        return loc;
    }

    /** Creates a manipulation destination without making it a navigation waypoint. */
    public Resource assertManipulationLocation(String label, double[] pData, double[] oData) {
        Resource pose = this.assertDiscretePose(pData);
        Resource orientation = this.assertDiscreteOrientation(oData);
        Resource location = this.assertResourceOfType(
            MetacognitionDictionary.NS.getUri() + "ManipulationLocation");
        this.assertProperty(location, MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", pose);
        this.assertProperty(location, MetacognitionDictionary.NS_DUL.getUri() + "hasQuality", orientation);
        this.assertDataProperty(location, MetacognitionDictionary.NS_SOHO.getUri() + "hasLabel", label);
        return location;
    }

}
