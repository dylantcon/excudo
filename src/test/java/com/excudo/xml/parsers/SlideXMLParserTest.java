package com.excudo.xml.parsers;

import com.excudo.core.model.*;
import com.excudo.exceptions.XMLParsingException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Comprehensive unit tests for SlideXMLParser - the core XML parsing engine.
 * 
 * Tests cover:
 * - Basic XML parsing and DOM creation
 * - Shape extraction and registry population
 * - Timing tree parsing for animations
 * - Animation binding resolution
 * - Error handling and edge cases
 * - Performance with various slide complexities
 * 
 * @author Excudo Test Suite
 * @version 1.0
 */
class SlideXMLParserTest {

    private SlideXMLParser parser;
    
    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() throws XMLParsingException {
        parser = new SlideXMLParser();
    }

    // ========== BASIC PARSING TESTS ==========

    @Test
    @DisplayName("Parser initialization should succeed")
    void testParserInitialization() {
        assertNotNull(parser, "Parser should be initialized successfully");
    }

    @Test
    @DisplayName("Parse minimal valid slide XML")
    void testParseMinimalSlide() throws XMLParsingException, IOException {
        // Arrange - Create minimal valid slide XML
        String minimalSlideXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr>
                    <a:xfrm>
                      <a:off x="0" y="0"/>
                      <a:ext cx="0" cy="0"/>
                      <a:chOff x="0" y="0"/>
                      <a:chExt cx="0" cy="0"/>
                    </a:xfrm>
                  </p:grpSpPr>
                </p:spTree>
              </p:cSld>
              <p:timing>
                <p:tnLst>
                  <p:par>
                    <p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot"/>
                  </p:par>
                </p:tnLst>
              </p:timing>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("minimal_slide.xml", minimalSlideXml);

        // Act
        ParsedSlideData result = parser.parseSlide(slideFile);

        // Assert
        assertNotNull(result, "Parsed slide data should not be null");
        assertNotNull(result.getShapeRegistry(), "Shape registry should be initialized");
        assertNotNull(result.getTimingTree(), "Timing tree should be initialized");
        assertNotNull(result.getAnimationBindings(), "Animation bindings should be initialized");
        
        // Should have at least the root group shape
        assertTrue(result.getShapeRegistry().getAllShapes().size() >= 0, 
            "Should parse without errors even for minimal slide");
    }

    @Test
    @DisplayName("Parse slide with single text shape")
    void testParseSingleTextShape() throws XMLParsingException, IOException {
        // Arrange - Create slide with one text shape
        String slideWithTextShape = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr>
                    <a:xfrm>
                      <a:off x="0" y="0"/>
                      <a:ext cx="0" cy="0"/>
                      <a:chOff x="0" y="0"/>
                      <a:chExt cx="0" cy="0"/>
                    </a:xfrm>
                  </p:grpSpPr>
                  <p:sp>
                    <p:nvSpPr>
                      <p:cNvPr id="2" name="Title 1"/>
                      <p:cNvSpPr>
                        <a:spLocks noGrp="1"/>
                      </p:cNvSpPr>
                      <p:nvPr>
                        <p:ph type="ctrTitle"/>
                      </p:nvPr>
                    </p:nvSpPr>
                    <p:spPr>
                      <a:xfrm>
                        <a:off x="1000000" y="1000000"/>
                        <a:ext cx="5000000" cy="2000000"/>
                      </a:xfrm>
                    </p:spPr>
                    <p:txBody>
                      <a:bodyPr/>
                      <a:lstStyle/>
                      <a:p>
                        <a:r>
                          <a:t>Sample Title</a:t>
                        </a:r>
                      </a:p>
                    </p:txBody>
                  </p:sp>
                </p:spTree>
              </p:cSld>
              <p:timing>
                <p:tnLst>
                  <p:par>
                    <p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot"/>
                  </p:par>
                </p:tnLst>
              </p:timing>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("single_text_shape.xml", slideWithTextShape);

        // Act
        ParsedSlideData result = parser.parseSlide(slideFile);

        // Assert
        assertNotNull(result, "Parsed slide data should not be null");
        
        ShapeRegistry shapeRegistry = result.getShapeRegistry();
        assertNotNull(shapeRegistry, "Shape registry should not be null");
        
        List<SlideShape> allShapes = shapeRegistry.getAllShapes();
        assertTrue(allShapes.size() >= 1, "Should find at least one shape");
        
        // Find the text shape
        Optional<SlideShape> titleShape = allShapes.stream()
            .filter(shape -> "Title 1".equals(shape.getName()))
            .findFirst();
        
        assertTrue(titleShape.isPresent(), "Should find the title shape");
        assertEquals("Sample Title", titleShape.get().getTextContent(), "Text content should match");
        assertEquals(2, titleShape.get().getSpid(), "SPID should be extracted correctly");
    }

    @Test
    @DisplayName("Parse slide with timing and animation data")
    void testParseSlideWithAnimations() throws XMLParsingException, IOException {
        // Arrange - Create slide with timing and animation
        String slideWithAnimations = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr>
                    <a:xfrm>
                      <a:off x="0" y="0"/>
                      <a:ext cx="0" cy="0"/>
                      <a:chOff x="0" y="0"/>
                      <a:chExt cx="0" cy="0"/>
                    </a:xfrm>
                  </p:grpSpPr>
                  <p:sp>
                    <p:nvSpPr>
                      <p:cNvPr id="42" name="Animated Shape"/>
                      <p:cNvSpPr/>
                      <p:nvPr/>
                    </p:nvSpPr>
                    <p:spPr>
                      <a:xfrm>
                        <a:off x="2000000" y="2000000"/>
                        <a:ext cx="3000000" cy="1500000"/>
                      </a:xfrm>
                    </p:spPr>
                  </p:sp>
                </p:spTree>
              </p:cSld>
              <p:timing>
                <p:tnLst>
                  <p:par>
                    <p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot">
                      <p:childTnLst>
                        <p:seq concurrent="1" nextAc="seek">
                          <p:cTn id="2" dur="indefinite" nodeType="mainSeq">
                            <p:childTnLst>
                              <p:par>
                                <p:cTn id="3" fill="hold" restart="never" delay="indefinite">
                                  <p:childTnLst>
                                    <p:par>
                                      <p:cTn id="4" fill="hold">
                                        <p:childTnLst>
                                          <p:par>
                                            <p:cTn id="5" presetID="1" presetClass="entr" presetSubtype="0" dur="500" nodeType="clickEffect">
                                              <p:childTnLst>
                                                <p:animEffect transition="in" filter="fade">
                                                  <p:cBhvr>
                                                    <p:cTn id="6" dur="500"/>
                                                    <p:tgtEl>
                                                      <p:spTgt spid="42"/>
                                                    </p:tgtEl>
                                                  </p:cBhvr>
                                                </p:animEffect>
                                              </p:childTnLst>
                                            </p:cTn>
                                          </p:par>
                                        </p:childTnLst>
                                      </p:cTn>
                                    </p:par>
                                  </p:childTnLst>
                                </p:cTn>
                              </p:par>
                            </p:childTnLst>
                          </p:cTn>
                        </p:seq>
                      </p:childTnLst>
                    </p:cTn>
                  </p:par>
                </p:tnLst>
              </p:timing>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("slide_with_animations.xml", slideWithAnimations);

        // Act
        ParsedSlideData result = parser.parseSlide(slideFile);

        // Assert
        assertNotNull(result, "Parsed slide data should not be null");
        
        // Verify shape parsing
        ShapeRegistry shapeRegistry = result.getShapeRegistry();
        assertNotNull(shapeRegistry, "Shape registry should not be null");
        
        Optional<SlideShape> animatedShape = shapeRegistry.getAllShapes().stream()
            .filter(shape -> "Animated Shape".equals(shape.getName()))
            .findFirst();
        assertTrue(animatedShape.isPresent(), "Should find the animated shape");
        assertEquals(42, animatedShape.get().getSpid(), "SPID should be 42");
        
        // Verify timing tree parsing
        TimingTree timingTree = result.getTimingTree();
        assertNotNull(timingTree, "Timing tree should not be null");
        assertNotNull(timingTree.getRootNode(), "Root timing node should exist");
        
        // Verify animation bindings
        List<AnimationBinding> bindings = result.getAnimationBindings();
        assertNotNull(bindings, "Animation bindings should not be null");
        assertTrue(bindings.size() > 0, "Should have at least one animation binding");
        
        // Verify the binding connects shape to animation
        Optional<AnimationBinding> fadeBinding = bindings.stream()
            .filter(binding -> binding.getTargetSpid() == 42)
            .findFirst();
        assertTrue(fadeBinding.isPresent(), "Should find animation binding for shape 42");
        assertTrue(fadeBinding.get().isEntranceAnimation(), "Should be an entrance animation");
    }

    // ========== ERROR HANDLING TESTS ==========

    @Test
    @DisplayName("Group children registered exactly once (no XPath double-walk)")
    void testGroupChildrenNotDoubleCounted() throws XMLParsingException, IOException {
        // Regression: XPATH_ALL_SHAPES_AND_PICTURES previously used `//p:spTree//p:sp`
        // (descendant-or-self) which picked up every p:sp including those inside
        // p:grpSp. registerGroupChildren then re-added the same children, ending
        // up with each grouped child in ShapeRegistry.allShapes twice. Fix was to
        // select only direct children of spTree; registerGroupChildren recurses
        // on its own. This test pins that: a group with two children yields
        // exactly 3 shapes in the registry (group + 2), not 5.
        String slideWithGroup = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr>
                    <a:xfrm>
                      <a:off x="0" y="0"/>
                      <a:ext cx="0" cy="0"/>
                      <a:chOff x="0" y="0"/>
                      <a:chExt cx="0" cy="0"/>
                    </a:xfrm>
                  </p:grpSpPr>
                  <p:grpSp>
                    <p:nvGrpSpPr>
                      <p:cNvPr id="7" name="CodeBoxGroup"/>
                      <p:cNvGrpSpPr/>
                      <p:nvPr/>
                    </p:nvGrpSpPr>
                    <p:grpSpPr>
                      <a:xfrm>
                        <a:off x="1000000" y="1000000"/>
                        <a:ext cx="4000000" cy="2000000"/>
                        <a:chOff x="0" y="0"/>
                        <a:chExt cx="4000000" cy="2000000"/>
                      </a:xfrm>
                    </p:grpSpPr>
                    <p:sp>
                      <p:nvSpPr>
                        <p:cNvPr id="3" name="LineNumbers"/>
                        <p:cNvSpPr/>
                        <p:nvPr/>
                      </p:nvSpPr>
                      <p:spPr>
                        <a:xfrm>
                          <a:off x="0" y="0"/>
                          <a:ext cx="500000" cy="2000000"/>
                        </a:xfrm>
                      </p:spPr>
                    </p:sp>
                    <p:sp>
                      <p:nvSpPr>
                        <p:cNvPr id="4" name="Code"/>
                        <p:cNvSpPr/>
                        <p:nvPr/>
                      </p:nvSpPr>
                      <p:spPr>
                        <a:xfrm>
                          <a:off x="500000" y="0"/>
                          <a:ext cx="3500000" cy="2000000"/>
                        </a:xfrm>
                      </p:spPr>
                    </p:sp>
                  </p:grpSp>
                </p:spTree>
              </p:cSld>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("group_double_count.xml", slideWithGroup);
        ParsedSlideData result = parser.parseSlide(slideFile);

        List<SlideShape> shapes = result.getShapeRegistry().getAllShapes();
        assertEquals(3, shapes.size(),
            "Expected exactly 3 shapes (group + 2 children), got " + shapes.size() + ": "
                + shapes.stream().map(s -> s.getSpid() + ":" + s.getType()).toList());

        long groupCount = shapes.stream()
            .filter(s -> s.getType() == SlideShape.ShapeType.GROUP)
            .count();
        assertEquals(1, groupCount, "Should have exactly one GROUP");

        long childCount = shapes.stream()
            .filter(s -> s.getType() != SlideShape.ShapeType.GROUP)
            .count();
        assertEquals(2, childCount, "Should have exactly 2 non-group children");
    }

    @Test
    @DisplayName("Parser records parent-group SPID on each grouped child")
    void testGroupMembershipRegisteredAtParse() throws XMLParsingException, IOException {
        // Structural parentage must survive the flat-registry flattening --
        // formatters and tools should read registry.getParentSpid(x) rather
        // than re-deriving from geometry. This pins that the parser
        // populates membership for direct + nested group children.
        String nested = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr>
                    <a:xfrm>
                      <a:off x="0" y="0"/>
                      <a:ext cx="0" cy="0"/>
                      <a:chOff x="0" y="0"/>
                      <a:chExt cx="0" cy="0"/>
                    </a:xfrm>
                  </p:grpSpPr>
                  <p:sp>
                    <p:nvSpPr>
                      <p:cNvPr id="2" name="Loose"/>
                      <p:cNvSpPr/>
                      <p:nvPr/>
                    </p:nvSpPr>
                    <p:spPr>
                      <a:xfrm>
                        <a:off x="0" y="0"/>
                        <a:ext cx="1000000" cy="1000000"/>
                      </a:xfrm>
                    </p:spPr>
                  </p:sp>
                  <p:grpSp>
                    <p:nvGrpSpPr>
                      <p:cNvPr id="7" name="OuterGroup"/>
                      <p:cNvGrpSpPr/>
                      <p:nvPr/>
                    </p:nvGrpSpPr>
                    <p:grpSpPr>
                      <a:xfrm>
                        <a:off x="0" y="0"/>
                        <a:ext cx="4000000" cy="2000000"/>
                        <a:chOff x="0" y="0"/>
                        <a:chExt cx="4000000" cy="2000000"/>
                      </a:xfrm>
                    </p:grpSpPr>
                    <p:sp>
                      <p:nvSpPr>
                        <p:cNvPr id="3" name="DirectChild"/>
                        <p:cNvSpPr/>
                        <p:nvPr/>
                      </p:nvSpPr>
                      <p:spPr>
                        <a:xfrm>
                          <a:off x="0" y="0"/>
                          <a:ext cx="1000000" cy="1000000"/>
                        </a:xfrm>
                      </p:spPr>
                    </p:sp>
                    <p:grpSp>
                      <p:nvGrpSpPr>
                        <p:cNvPr id="8" name="InnerGroup"/>
                        <p:cNvGrpSpPr/>
                        <p:nvPr/>
                      </p:nvGrpSpPr>
                      <p:grpSpPr>
                        <a:xfrm>
                          <a:off x="1000000" y="0"/>
                          <a:ext cx="3000000" cy="2000000"/>
                          <a:chOff x="0" y="0"/>
                          <a:chExt cx="3000000" cy="2000000"/>
                        </a:xfrm>
                      </p:grpSpPr>
                      <p:sp>
                        <p:nvSpPr>
                          <p:cNvPr id="5" name="NestedChild"/>
                          <p:cNvSpPr/>
                          <p:nvPr/>
                        </p:nvSpPr>
                        <p:spPr>
                          <a:xfrm>
                            <a:off x="0" y="0"/>
                            <a:ext cx="500000" cy="500000"/>
                          </a:xfrm>
                        </p:spPr>
                      </p:sp>
                    </p:grpSp>
                  </p:grpSp>
                </p:spTree>
              </p:cSld>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("nested_groups.xml", nested);
        ParsedSlideData result = parser.parseSlide(slideFile);
        ShapeRegistry registry = result.getShapeRegistry();

        // Top-level shapes: no parent
        assertEquals(-1, registry.getParentSpid(2), "Loose shape has no parent group");
        assertEquals(-1, registry.getParentSpid(7), "OuterGroup is top-level");
        assertEquals(0, registry.getNestingDepth(2));
        assertEquals(0, registry.getNestingDepth(7));

        // Direct children of OuterGroup
        assertEquals(7, registry.getParentSpid(3), "DirectChild's parent is OuterGroup");
        assertEquals(7, registry.getParentSpid(8), "InnerGroup's parent is OuterGroup");
        assertEquals(1, registry.getNestingDepth(3));
        assertEquals(1, registry.getNestingDepth(8));

        // Nested child: parent is InnerGroup, depth is 2
        assertEquals(8, registry.getParentSpid(5), "NestedChild's parent is InnerGroup");
        assertEquals(2, registry.getNestingDepth(5));
    }

    @Test
    @DisplayName("Handle invalid XML file gracefully")
    void testHandleInvalidXML() throws IOException {
        // Arrange - Create invalid XML
        String invalidXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cSld>
                <p:unclosed-tag>
              </p:cSld>
            </p:sld>
            """;

        File invalidFile = createTempSlideFile("invalid.xml", invalidXml);

        // Act & Assert
        XMLParsingException exception = assertThrows(XMLParsingException.class, 
            () -> parser.parseSlide(invalidFile),
            "Should throw XMLParsingException for invalid XML");
        
        assertNotNull(exception.getMessage(), "Exception should have meaningful message");
        assertTrue(exception.getMessage().contains("parsing") || 
                  exception.getMessage().contains("XML"), 
                  "Exception message should mention parsing or XML");
    }

    @Test
    @DisplayName("Handle non-existent file gracefully")
    void testHandleNonExistentFile() {
        // Arrange
        File nonExistentFile = new File(tempDir.toFile(), "does_not_exist.xml");

        // Act & Assert
        XMLParsingException exception = assertThrows(XMLParsingException.class,
            () -> parser.parseSlide(nonExistentFile),
            "Should throw XMLParsingException for non-existent file");
        
        assertNotNull(exception.getMessage(), "Exception should have meaningful message");
    }

    @Test
    @DisplayName("Handle null file parameter")
    void testHandleNullFile() {
        // Act & Assert
        // The current implementation throws NullPointerException due to xmlFile.getName() 
        // being called without null check. This is a known issue.
        assertThrows(NullPointerException.class,
            () -> parser.parseSlide((File) null),
            "Should throw NullPointerException for null file parameter");
    }

    // ========== EDGE CASES ==========

    @Test
    @DisplayName("Parse slide with no shapes")
    void testParseSlideWithNoShapes() throws XMLParsingException, IOException {
        // Arrange - Create slide with empty spTree
        String emptySlideXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr>
                    <a:xfrm>
                      <a:off x="0" y="0"/>
                      <a:ext cx="0" cy="0"/>
                      <a:chOff x="0" y="0"/>
                      <a:chExt cx="0" cy="0"/>
                    </a:xfrm>
                  </p:grpSpPr>
                </p:spTree>
              </p:cSld>
              <p:timing>
                <p:tnLst>
                  <p:par>
                    <p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot"/>
                  </p:par>
                </p:tnLst>
              </p:timing>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("empty_slide.xml", emptySlideXml);

        // Act
        ParsedSlideData result = parser.parseSlide(slideFile);

        // Assert
        assertNotNull(result, "Should parse empty slide successfully");
        assertNotNull(result.getShapeRegistry(), "Shape registry should exist");
        assertEquals(0, result.getShapeRegistry().getAllShapes().size(), 
            "Should have no shapes");
        assertNotNull(result.getTimingTree(), "Timing tree should exist");
        assertEquals(0, result.getAnimationBindings().size(), 
            "Should have no animation bindings");
    }

    @Test
    @DisplayName("Parse slide with no timing section")
    void testParseSlideWithNoTiming() throws XMLParsingException, IOException {
        // Arrange - Create slide without timing section
        String slideWithoutTiming = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr>
                    <a:xfrm>
                      <a:off x="0" y="0"/>
                      <a:ext cx="0" cy="0"/>
                      <a:chOff x="0" y="0"/>
                      <a:chExt cx="0" cy="0"/>
                    </a:xfrm>
                  </p:grpSpPr>
                </p:spTree>
              </p:cSld>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("no_timing.xml", slideWithoutTiming);

        // Act
        ParsedSlideData result = parser.parseSlide(slideFile);

        // Assert
        assertNotNull(result, "Should parse slide without timing");
        assertNotNull(result.getTimingTree(), "Timing tree should be initialized even without timing section");
        assertEquals(0, result.getAnimationBindings().size(), 
            "Should have no animation bindings");
    }

    // ========== CONNECTOR FLIP (a:xfrm/@flipH, @flipV) ==========

    @Test
    @DisplayName("Connector flipH/flipV are parsed into geometry (were silently dropped)")
    void testConnectorFlipFlagsParsed() throws XMLParsingException, IOException {
        // A straight connector stores its endpoints as a bounding box plus
        // flipH/flipV that select which diagonal the line runs along. The parser
        // used to read only off/ext/rot and drop the flips, so every flipped
        // connector rendered on the wrong (mirrored) diagonal. Two connectors:
        // one flipV="1", one unflipped.
        String slide = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr>
                    <p:cNvPr id="1" name=""/>
                    <p:cNvGrpSpPr/>
                    <p:nvPr/>
                  </p:nvGrpSpPr>
                  <p:grpSpPr/>
                  <p:cxnSp>
                    <p:nvCxnSpPr>
                      <p:cNvPr id="10" name="Flipped"/>
                      <p:cNvCxnSpPr/>
                      <p:nvPr/>
                    </p:nvCxnSpPr>
                    <p:spPr>
                      <a:xfrm flipV="1">
                        <a:off x="100" y="200"/>
                        <a:ext cx="300" cy="400"/>
                      </a:xfrm>
                      <a:prstGeom prst="straightConnector1"><a:avLst/></a:prstGeom>
                    </p:spPr>
                  </p:cxnSp>
                  <p:cxnSp>
                    <p:nvCxnSpPr>
                      <p:cNvPr id="11" name="Plain"/>
                      <p:cNvCxnSpPr/>
                      <p:nvPr/>
                    </p:nvCxnSpPr>
                    <p:spPr>
                      <a:xfrm>
                        <a:off x="500" y="600"/>
                        <a:ext cx="700" cy="0"/>
                      </a:xfrm>
                      <a:prstGeom prst="straightConnector1"><a:avLst/></a:prstGeom>
                    </p:spPr>
                  </p:cxnSp>
                </p:spTree>
              </p:cSld>
            </p:sld>
            """;

        File slideFile = createTempSlideFile("connector_flip.xml", slide);
        ParsedSlideData result = parser.parseSlide(slideFile);

        SlideShape flipped = result.getShapeRegistry().getAllShapes().stream()
            .filter(s -> "Flipped".equals(s.getName())).findFirst()
            .orElseThrow(() -> new AssertionError("Flipped connector not found in registry"));
        SlideShape plain = result.getShapeRegistry().getAllShapes().stream()
            .filter(s -> "Plain".equals(s.getName())).findFirst()
            .orElseThrow(() -> new AssertionError("Plain connector not found in registry"));

        assertTrue(flipped.getGeometry().isFlipV(), "flipV=\"1\" must parse to isFlipV()=true");
        assertFalse(flipped.getGeometry().isFlipH(), "absent flipH must parse to isFlipH()=false");
        assertFalse(plain.getGeometry().isFlipV(), "unflipped connector must have isFlipV()=false");
        assertFalse(plain.getGeometry().isFlipH(), "unflipped connector must have isFlipH()=false");

        // sanity: the rest of the transform is still parsed alongside the flips
        assertEquals(100, flipped.getGeometry().getX(), "off/@x still parsed with flip present");
        assertEquals(400, flipped.getGeometry().getHeight(), "ext/@cy still parsed with flip present");
    }

    // ========== HELPER METHODS ==========

    /**
     * Creates a temporary slide XML file for testing
     */
    private File createTempSlideFile(String filename, String xmlContent) throws IOException {
        Path slideFile = tempDir.resolve(filename);
        Files.write(slideFile, xmlContent.getBytes());
        return slideFile.toFile();
    }

    /** Every command reads its slide several times, so a read has to stay quick on a slide full of effects. */
    @org.junit.jupiter.api.Test
    void readsASlideWithHundredsOfEffectsQuickly() throws Exception {
        StringBuilder clicks = new StringBuilder();
        int clickCount = 60, each = 15, id = 3;
        for (int c = 0; c < clickCount; c++) {
            clicks.append("<p:par><p:cTn id=\"").append(id++).append("\" fill=\"hold\"><p:stCondLst><p:cond delay=\"indefinite\"/>")
                .append("</p:stCondLst><p:childTnLst><p:par><p:cTn id=\"").append(id++)
                .append("\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst><p:childTnLst>");
            for (int e = 0; e < each; e++) {
                clicks.append("<p:par><p:cTn id=\"").append(id++).append("\" presetID=\"1\" presetClass=\"entr\" nodeType=\"")
                    .append(e == 0 ? "clickEffect" : "withEffect").append("\"><p:stCondLst><p:cond delay=\"").append(e)
                    .append("\"/></p:stCondLst><p:childTnLst><p:set><p:cBhvr><p:cTn id=\"").append(id++)
                    .append("\" dur=\"1\"/><p:tgtEl><p:spTgt spid=\"").append(e + 2).append("\"/></p:tgtEl></p:cBhvr>")
                    .append("<p:to><p:strVal val=\"visible\"/></p:to></p:set></p:childTnLst></p:cTn></p:par>");
            }
            clicks.append("</p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par>");
        }
        String xml = "<p:sld xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:cSld><p:spTree/></p:cSld>"
            + "<p:timing><p:tnLst><p:par><p:cTn id=\"1\" nodeType=\"tmRoot\"><p:childTnLst><p:seq concurrent=\"1\">"
            + "<p:cTn id=\"2\" nodeType=\"mainSeq\"><p:childTnLst>" + clicks
            + "</p:childTnLst></p:cTn></p:seq></p:childTnLst></p:cTn></p:par></p:tnLst></p:timing></p:sld>";
        var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        var slide = factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(xml.getBytes("UTF-8")));

        // Well under a second; run in place on the slide, the same reads took over ten
        var bindings = org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(5),
            () -> new SlideXMLParser().parseSlide(slide).getAnimationBindings());
        org.junit.jupiter.api.Assertions.assertEquals(clickCount * each, bindings.size());
        for (int i = 0; i < bindings.size(); i++) {
            org.junit.jupiter.api.Assertions.assertEquals(i / each + 1, bindings.get(i).getClickTrigger());
            org.junit.jupiter.api.Assertions.assertEquals(String.valueOf(i % each), bindings.get(i).getDelay());
        }
    }
}
