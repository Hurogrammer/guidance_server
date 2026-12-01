package esum.escm.guidance_server.content;

import net.sourceforge.plantuml.FileFormat;
import net.sourceforge.plantuml.FileFormatOption;
import net.sourceforge.plantuml.SourceStringReader;
import net.sourceforge.plantuml.error.PSystemError;
import net.sourceforge.plantuml.preproc.Defines;
import net.sourceforge.plantuml.security.SecurityUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Semaphore;

final class PlantUmlRenderer {
    private static final int MAX_SOURCE_BYTES = 10 * 1024 * 1024;
    private static final Semaphore RENDER_SLOTS = new Semaphore(2);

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
        return svg.toByteArray();
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
