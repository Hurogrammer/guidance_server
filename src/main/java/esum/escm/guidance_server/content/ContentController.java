package esum.escm.guidance_server.content;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

@CrossOrigin(exposedHeaders = {"Content-Disposition", "Content-Length", "Content-Range", "Accept-Ranges"})
@RestController
public class ContentController {
    private final ContentService content;
    public ContentController(ContentService content) { this.content = content; }

    @GetMapping("/api/menus/{menuId}/blocks")
    public List<ContentService.BlockResponse> list(@PathVariable String menuId, @RequestParam(required = false) String usrTpc) {
        return usrTpc == null ? content.list(menuId) : content.list(menuId, usrTpc);
    }

    @PostMapping("/api/menus/{menuId}/blocks")
    public ContentService.BlockResponse create(@PathVariable String menuId, @RequestBody ContentService.CreateRequest request,
                                               @RequestAttribute(ContentWebConfiguration.ADMIN_ATTRIBUTE) String admin,
                                               @RequestParam(required = false) String usrTpc) throws IOException {
        if (ContentService.PLANT_UML_TYPE.equals(request.type())) {
            String fileName = ContentFilePolicy.fileName(request.fileName());
            var svg = PlantUmlRenderer.render(request.body());
            return content.createPlantUml(menuId, usrTpc, admin, fileName, request.body(), request.allowAi(), svg);
        }
        return usrTpc == null ? content.create(menuId, request, admin) : content.create(menuId, request, admin, usrTpc);
    }

    /** Any signed-in member can add a Markdown file to a page. */
    @PostMapping("/api/menus/{menuId}/markdown")
    public ContentService.BlockResponse uploadMarkdown(@PathVariable String menuId, @RequestBody ContentService.MarkdownRequest request,
                                                       @RequestAttribute(ContentWebConfiguration.MEMBER_ATTRIBUTE) String member,
                                                       @RequestParam(required = false) String usrTpc) {
        String fileName = ContentFilePolicy.fileName(request.fileName());
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".md") && !lowerName.endsWith(".markdown")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a Markdown file (.md or .markdown).");
        }
        // Draw the diagrams before the database transaction starts.
        var diagrams = MarkdownDiagrams.render(request.body());
        return content.createMarkdown(menuId, usrTpc, member, fileName, request.body(), request.allowAi(), diagrams);
    }

    /** The IDs of the Markdown blocks on this page that the signed-in member uploaded. */
    @GetMapping("/api/menus/{menuId}/markdown/mine")
    public List<String> ownMarkdown(@PathVariable String menuId,
                                    @RequestAttribute(ContentWebConfiguration.MEMBER_ATTRIBUTE) String member,
                                    @RequestParam(required = false) String usrTpc) {
        return content.ownMarkdownIds(menuId, usrTpc, member);
    }

    /** The uploader deletes an own Markdown file. Admins delete any block with DELETE /api/blocks/{id}. */
    @DeleteMapping("/api/markdown/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOwnMarkdown(@PathVariable String id,
                                  @RequestAttribute(ContentWebConfiguration.MEMBER_ATTRIBUTE) String member) {
        content.deleteOwnMarkdown(id, member);
    }

    @PutMapping("/api/blocks/{id}")
    public ContentService.BlockResponse update(@PathVariable String id, @RequestBody ContentService.UpdateRequest request,
                                               @RequestAttribute(ContentWebConfiguration.ADMIN_ATTRIBUTE) String admin) {
        return content.update(id, request, admin);
    }

    @PutMapping("/api/blocks/{id}/opened")
    public ContentService.OpenStateResponse setOpened(@PathVariable String id, @RequestBody ContentService.OpenStateRequest request) {
        return content.setOpened(id, request);
    }

    @DeleteMapping("/api/blocks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id) { content.delete(id); }

    @PostMapping(value = "/api/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ContentService.UploadResponse upload(@RequestParam("file") MultipartFile file,
                                                @RequestParam(required = false) String type,
                                                @RequestAttribute(ContentWebConfiguration.ADMIN_ATTRIBUTE) String admin) throws IOException {
        return content.upload(file, type, admin);
    }

    @GetMapping("/api/files/{id}")
    public ResponseEntity<Resource> file(@PathVariable String id, HttpServletRequest request) throws IOException {
        return fileResponse(content.file(id), false, request.getMethod().equals("HEAD"));
    }

    @GetMapping(path = "/api/files/{id}", params = "format=svg")
    public ResponseEntity<Resource> svgPreview(@PathVariable String id, HttpServletRequest request) throws IOException {
        var legacy = content.legacyPlantUmlSource(id);
        if (legacy.isEmpty()) return file(id, request);
        var diagram = legacy.get();
        var svg = new ByteArrayResource(PlantUmlRenderer.render(diagram.source()));
        var preview = new ContentService.StoredFile(svg, diagram.fileName(), ContentService.SVG_CONTENT_TYPE, ContentService.PLANT_UML_TYPE);
        return fileResponse(preview, false, request.getMethod().equals("HEAD"));
    }

    @GetMapping("/api/files/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable String id, HttpServletRequest request) throws IOException {
        return fileResponse(content.file(id), true, request.getMethod().equals("HEAD"));
    }

    private ResponseEntity<Resource> fileResponse(ContentService.StoredFile file, boolean download, boolean head) throws IOException {
        String name = file.name();
        boolean svg = ContentService.SVG_CONTENT_TYPE.equals(file.contentType());
        if (ContentService.PLANT_UML_TYPE.equals(file.type())) {
            int extension = name.lastIndexOf('.');
            name = (extension > 0 ? name.substring(0, extension) : name) + (svg ? ".svg" : ".png");
        } else if (ContentService.MARKDOWN_TYPE.equals(file.type())) {
            // The saved file of a Markdown block is the JSON list of its drawn diagrams.
            int extension = name.lastIndexOf('.');
            name = (extension > 0 ? name.substring(0, extension) : name) + ".diagrams.json";
        }
        var disposition = (download || file.type().equals("file") ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(name, StandardCharsets.UTF_8).build();
        var response = ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header("X-Content-Type-Options", "nosniff");
        if (svg) {
            // Protect SVG files when opened directly.
            response.header("Content-Security-Policy", "sandbox; default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
                    .header("Referrer-Policy", "no-referrer");
        }
        return head ? response.contentLength(file.resource().contentLength()).build() : response.body(file.resource());
    }
}
