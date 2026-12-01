package esum.escm.guidance_server.content;

import net.sourceforge.plantuml.FileFormat;
import net.sourceforge.plantuml.FileFormatOption;
import net.sourceforge.plantuml.SourceStringReader;
import net.sourceforge.plantuml.error.PSystemError;
import net.sourceforge.plantuml.preproc.Defines;
import net.sourceforge.plantuml.security.SecurityUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.xml.namespace.QName;
import javax.xml.stream.XMLEventFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.Attribute;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;

final class PlantUmlRenderer {
    private static final int MAX_SOURCE_BYTES = 10 * 1024 * 1024;
    private static final Semaphore RENDER_SLOTS = new Semaphore(2);
    private static final QName SVG_TEXT = new QName("http://www.w3.org/2000/svg", "text");
    private static final QName TEXT_LENGTH = new QName("textLength");
    private static final QName LENGTH_ADJUST = new QName("lengthAdjust");

    static {
        // Render uploaded files with PlantUML's restricted profile.
        SecurityUtils.setCommandLineProperty("PLANTUML_SECURITY_PROFILE", "SANDBOX");
    }

    private PlantUmlRenderer() {}

    static byte[] render(String source) throws IOException {
        if (source == null || source.isBlank()) throw badRequest("Choose a non-empty PlantUML file.");
        if (source.length() > MAX_SOURCE_BYTES || source.getBytes(StandardCharsets.UTF_8).length > MAX_SOURCE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "PlantUML files must be 10 MiB or smaller.");
        }
        if (!RENDER_SLOTS.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The diagram renderer is busy. Try again shortly.");
        }
        try {
            return renderDiagram(source.startsWith("\uFEFF") ? source.substring(1) : source);
        } finally {
            RENDER_SLOTS.release();
        }
    }

    private static byte[] renderDiagram(String source) throws IOException {
        var reader = new SourceStringReader(Defines.createEmpty(), source, List.of("!pragma layout smetana"));
        var blocks = reader.getBlocks();
        if (blocks.size() != 1) throw badRequest("Upload a file containing one complete PlantUML diagram.");
        var diagram = blocks.getFirst().getDiagram();
        if (diagram instanceof PSystemError error) {
            var location = error.getLineLocation();
            String line = location == null || location.getPosition() < 0 ? "" : " near line " + (location.getPosition() + 1);
            throw badRequest("PlantUML could not read the diagram" + line + ". Check its syntax and includes.");
        }
        if (diagram.getNbImages() != 1) throw badRequest("Upload one diagram page per file.");
        var svg = new ByteArrayOutputStream();
        var image = diagram.exportDiagram(svg, 0, new FileFormatOption(FileFormat.SVG, false));
        if (image.getStatus() != 0 || svg.size() == 0) throw badRequest("PlantUML could not render the diagram.");
        if (svg.size() > ContentFilePolicy.MAX_BYTES) throw badRequest("The rendered diagram must be 15 MB or smaller.");
        return fitSvgLabels(svg.toByteArray());
    }

    private static byte[] fitSvgLabels(byte[] svg) throws IOException {
        var input = XMLInputFactory.newDefaultFactory();
        input.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        input.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        var output = new ByteArrayOutputStream(svg.length);
        try {
            var reader = input.createXMLEventReader(new ByteArrayInputStream(svg));
            var writer = XMLOutputFactory.newDefaultFactory()
                    .createXMLEventWriter(output, StandardCharsets.UTF_8.name());
            var events = XMLEventFactory.newDefaultFactory();
            while (reader.hasNext()) {
                var event = reader.nextEvent();
                if (event.isStartElement()) {
                    var element = event.asStartElement();
                    if (SVG_TEXT.equals(element.getName()) && element.getAttributeByName(TEXT_LENGTH) != null
                            && element.getAttributeByName(LENGTH_ADJUST) == null) {
                        // Browsers apply lengthAdjust on the label itself. Fit the glyphs within
                        // PlantUML's measured width instead of compressing the gaps between them.
                        var attributes = new ArrayList<Attribute>();
                        element.getAttributes().forEachRemaining(attributes::add);
                        attributes.add(events.createAttribute(LENGTH_ADJUST, "spacingAndGlyphs"));
                        event = events.createStartElement(element.getName(), attributes.iterator(), element.getNamespaces());
                    }
                }
                writer.add(event);
            }
            writer.close();
            reader.close();
        } catch (XMLStreamException error) {
            throw new IOException("Could not prepare the rendered PlantUML SVG.", error);
        }
        if (output.size() > ContentFilePolicy.MAX_BYTES) throw badRequest("The rendered diagram must be 15 MB or smaller.");
        return output.toByteArray();
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
