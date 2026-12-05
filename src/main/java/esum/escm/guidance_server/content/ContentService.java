package esum.escm.guidance_server.content;

import com.fasterxml.jackson.annotation.JsonProperty;
import esum.escm.guidance_server.codeupload.CodeSourceKey;
import esum.escm.guidance_server.entities.ContentBlock;
import esum.escm.guidance_server.entities.PageCodeCommentKey;
import esum.escm.guidance_server.entities.UploadedCodeComment;
import esum.escm.guidance_server.menu.MenuScope;
import esum.escm.guidance_server.repositories.ContentBlockPayloadRepository;
import esum.escm.guidance_server.repositories.ContentBlockRepository;
import esum.escm.guidance_server.repositories.UploadedCodeCommentRepository;
import org.hibernate.Hibernate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class ContentService {
    static final String PLANT_UML_TYPE = "plantuml";
    static final String MARKDOWN_TYPE = "markdown";
    static final String SVG_CONTENT_TYPE = "image/svg+xml";
    private static final Set<String> TYPES = Set.of("text", "image", "video", "file");
    private static final Pattern FILE_PATH = Pattern.compile("(?:.*/)?api/files/([0-9a-fA-F-]{36})");
    private final MenuScope menus;
    private final ContentBlockRepository blocks;
    private final ContentBlockPayloadRepository payloads;
    private final UploadedCodeCommentRepository comments;
    private final VideoStorage videos;

    public ContentService(MenuScope menus, ContentBlockRepository blocks, ContentBlockPayloadRepository payloads,
                          UploadedCodeCommentRepository comments, VideoStorage videos) {
        this.menus = menus;
        this.blocks = blocks;
        this.payloads = payloads;
        this.comments = comments;
        this.videos = videos;
    }

    @Transactional(readOnly = true)
    public List<BlockResponse> list(String menuId) {
        return list(menuId, null);
    }

    @Transactional(readOnly = true)
    public List<BlockResponse> list(String menuId, String userType) {
        String menu = menus.requireId(menuId, userType, false);
        var page = blocks.findByMenuIdOrderBySortOrderAscIdAsc(menu);
        var descriptions = page.stream().anyMatch(ContentBlock::isCode) ? codeDescriptions(menu) : Map.<String, String>of();
        return page.stream().map(block -> response(block, block.isCode() ? descriptions.get(block.codeReference()) : null)).toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void attachCode(String menuId, String userType, String reference, String description, Integer allowAi, String admin) {
        String body = description == null ? null : validatedBody(description, "code");
        int flag = validatedAllowAi(allowAi);
        String menu = menus.requireId(menuId, userType, true);
        var existing = blocks.findByMenuIdAndType(menu, "code").stream()
                .filter(block -> reference.equals(block.codeReference())).findFirst();
        if (body != null) saveCodeDescription(menu, reference, body);
        if (existing.isPresent()) {
            existing.get().setAllowAi(flag);
            existing.get().setLanguageCode(LanguageCode.of(flag));
        } else {
            var block = new ContentBlock("code", "", admin);
            block.setFile(reference, null, 0);
            block.attachTo(menu, nextOrder(menu), "", flag, LanguageCode.of(flag));
            blocks.save(block);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void updateLinkedCodeAllowAi(String reference, Integer allowAi) {
        int flag = validatedAllowAi(allowAi);
        blocks.updateLinkedAllowAi(reference, flag, LanguageCode.of(flag));
    }

    public String codeReference(String id) {
        return blocks.findByIdAndMenuIdIsNotNull(id).filter(ContentBlock::isCode)
                .map(ContentBlock::codeReference).orElseThrow(() -> notFound("Code block not found"));
    }

    @Transactional(rollbackFor = IOException.class)
    public UploadResponse upload(MultipartFile file, String expectedType, String admin) throws IOException {
        var info = ContentFilePolicy.inspect(file);
        if (expectedType != null && !expectedType.equals(info.type())) throw badRequest("Choose a file matching the selected content type");
        var block = new ContentBlock(info.type(), "", admin);
        block.setFile(info.name(), info.contentType(), info.size());
        String id = blocks.saveAndFlush(block).getId();
        if (info.type().equals("video")) {
            payloads.storeData(id, Hibernate.getLobHelper().createBlob(videos.store(file)));
        } else {
            try (var stream = file.getInputStream()) {
                payloads.storeData(id, Hibernate.getLobHelper().createBlob(stream, info.size()));
            }
        }
        return new UploadResponse("/api/files/" + id, info.type(), info.name(), info.contentType(), info.size());
    }

    @Transactional
    public BlockResponse create(String menuId, CreateRequest request, String admin) {
        return create(menuId, request, admin, null);
    }

    @Transactional
    public BlockResponse create(String menuId, CreateRequest request, String admin, String userType) {
        if (request.type() == null || !TYPES.contains(request.type())) throw badRequest("Choose text, image, video, or file content");
        String body = validatedBody(request.body() == null ? "" : request.body(), request.type());
        int allowAi = validatedAllowAi(request.allowAi());
        // Text follows allow_ai. An image, video or file sends language_code for its caption.
        String language = request.languageCode() == null
                ? LanguageCode.of(allowAi) : LanguageCode.validated(request.languageCode());
        String menu = menus.requireId(menuId, userType, true);
        int order = nextOrder(menu);
        if (request.type().equals("text")) {
            if (request.fileUrl() != null) throw badRequest("Text blocks cannot contain a file URL");
            var block = new ContentBlock("text", body, admin);
            block.attachTo(menu, order, body, allowAi, language);
            return response(blocks.save(block), null);
        }
        var upload = pendingUpload(fileId(request.fileUrl()), admin);
        if (!upload.getType().equals(request.type())) throw badRequest("The uploaded file does not match the block type");
        upload.attachTo(menu, order, body, allowAi, language);
        return response(upload, null);
    }

    @Transactional
    public BlockResponse createPlantUml(String menuId, String userType, String admin, String fileName,
                                        String source, Integer allowAi, byte[] svg) {
        int flag = validatedAllowAi(allowAi);
        String menu = menus.requireId(menuId, userType, true);
        var block = new ContentBlock(PLANT_UML_TYPE, source, admin);
        block.setFile(fileName, SVG_CONTENT_TYPE, svg.length);
        block.attachTo(menu, nextOrder(menu), source, flag, LanguageCode.of(flag));
        blocks.saveAndFlush(block);
        payloads.storeData(block.getId(), Hibernate.getLobHelper().createBlob(svg));
        return response(block, null);
    }

    /** The member can be any signed-in account. The drawn PlantUML diagrams are saved as one JSON file. */
    @Transactional
    public BlockResponse createMarkdown(String menuId, String userType, String member, String fileName,
                                        String source, Integer allowAi, byte[] diagrams) {
        int flag = validatedAllowAi(allowAi);
        String menu = menus.requireId(menuId, userType, true);
        var block = new ContentBlock(MARKDOWN_TYPE, source, member);
        block.setFile(fileName, MarkdownDiagrams.CONTENT_TYPE, diagrams.length);
        block.attachTo(menu, nextOrder(menu), source, flag, LanguageCode.of(flag));
        blocks.saveAndFlush(block);
        payloads.storeData(block.getId(), Hibernate.getLobHelper().createBlob(diagrams));
        return response(block, null);
    }

    /** The page shows Delete to a member only on these blocks. The public list does not name the uploader. */
    @Transactional(readOnly = true)
    public List<String> ownMarkdownIds(String menuId, String userType, String member) {
        String menu = menus.requireId(menuId, userType, false);
        return blocks.findByMenuIdAndType(menu, MARKDOWN_TYPE).stream()
                .filter(block -> member.equals(block.getCreatedBy())).map(ContentBlock::getId).toList();
    }

    /** A member who is not an admin can delete only the Markdown files that the same account uploaded. */
    @Transactional
    public void deleteOwnMarkdown(String id, String member) {
        var block = lockPublishedBlock(id);
        if (!MARKDOWN_TYPE.equals(block.getType())) throw notFound("Markdown file not found");
        if (!member.equals(block.getCreatedBy())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can delete only the Markdown files that you uploaded.");
        }
        blocks.delete(block);
    }

    @Transactional
    public BlockResponse update(String id, UpdateRequest patch, String admin) {
        if (patch.allowAi() != null) validatedAllowAi(patch.allowAi());
        if (patch.languageCode() != null) LanguageCode.validated(patch.languageCode());
        var block = lockPublishedBlock(id);
        if (block.isCode() && patch.fileUrl() != null) throw badRequest("Use Add code to replace a saved source.");
        if (PLANT_UML_TYPE.equals(block.getType()) && (patch.body() != null || patch.fileUrl() != null)) {
            throw badRequest("Upload a new PlantUML file to change this diagram.");
        }
        if (MARKDOWN_TYPE.equals(block.getType()) && (patch.body() != null || patch.fileUrl() != null)) {
            throw badRequest("Upload a new Markdown file to change this document.");
        }
        if (patch.body() != null) {
            String body = validatedBody(patch.body(), block.getType());
            if (block.isCode()) saveCodeDescription(block.getMenuId(), block.codeReference(), body);
            else block.setBody(body);
        }
        if (patch.allowAi() != null) {
            block.setAllowAi(patch.allowAi());
            // Without its own language_code, the block follows the new allow_ai.
            if (patch.languageCode() == null) block.setLanguageCode(LanguageCode.of(patch.allowAi()));
        }
        if (patch.languageCode() != null) block.setLanguageCode(patch.languageCode());
        if (patch.sortOrder() != null) {
            if (patch.sortOrder() < 1) throw badRequest("sortOrder must be at least 1");
            block.setSortOrder(patch.sortOrder());
        }
        if (patch.fileUrl() != null) {
            if (block.getType().equals("text")) throw badRequest("Text blocks cannot contain a file URL");
            String sourceId = fileId(patch.fileUrl());
            if (!sourceId.equals(id)) {
                var upload = pendingUpload(sourceId, admin);
                if (!upload.getType().equals(block.getType())) throw badRequest("The replacement file does not match the block type");
                retireVideo(block);
                payloads.copyData(sourceId, id);
                block.setFile(upload.getFileName(), upload.getContentType(), upload.getFileSize());
                blocks.delete(upload);
            }
        }
        return response(block, block.isCode() ? codeDescriptions(block.getMenuId()).get(block.codeReference()) : null);
    }

    @Transactional
    public OpenStateResponse setOpened(String id, OpenStateRequest request) {
        Integer opened = request.isOpened();
        if (opened == null || (opened != 0 && opened != 1)) throw badRequest("is_opened must be 0 or 1");
        var block = lockPublishedBlock(id);
        block.setOpened(opened);
        return new OpenStateResponse(id, opened);
    }

    @Transactional
    public void delete(String id) {
        var block = lockPublishedBlock(id);
        retireVideo(block);
        if (block.isCode()) {
            comments.findForPage(block.getMenuId()).stream()
                    .filter(comment -> comment.getId().source().reference().equals(block.codeReference()))
                    .findFirst().ifPresent(comments::delete);
        }
        blocks.delete(block);
    }

    /** The branch deletion holds the page's menu lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteForPage(String menuId) {
        blocks.flush();
        payloads.findPageVideoReferences(menuId, VideoStorage.REFERENCE_BYTES).forEach(videos::deleteAfterCommit);
        blocks.deleteForPage(menuId);
        comments.deleteForPage(menuId);
    }

    @Transactional(readOnly = true)
    public Optional<LegacyPlantUmlSource> legacyPlantUmlSource(String id) {
        return blocks.findByIdAndMenuIdIsNotNull(id)
                .filter(block -> PLANT_UML_TYPE.equals(block.getType()) && MediaType.IMAGE_PNG_VALUE.equals(block.getContentType()))
                .map(block -> new LegacyPlantUmlSource(block.getFileName(), block.getBody()));
    }

    @Transactional(readOnly = true)
    public StoredFile file(String id) {
        var file = payloads.findPublishedFile(id).orElseThrow(() -> notFound("File not found"));
        try (var stream = file.getData().getBinaryStream()) {
            byte[] bytes = stream.readAllBytes();
            Resource resource = file.getType().equals("video") && VideoStorage.isReference(bytes)
                    ? videos.resource(bytes, file.getFileSize()) : new ByteArrayResource(bytes);
            return new StoredFile(resource, file.getFileName(), file.getContentType(), file.getType());
        } catch (IOException | SQLException error) {
            throw new DataRetrievalFailureException("Could not read stored file", error);
        }
    }

    private ContentBlock lockPublishedBlock(String id) {
        String menu = blocks.findPublishedMenu(id).orElseThrow(() -> notFound("Content block not found"));
        menus.requireId(menu, null, true);
        return blocks.lockPublishedBlock(id, menu).orElseThrow(() -> notFound("Content block not found"));
    }

    private void retireVideo(ContentBlock block) {
        if (block.getType().equals("video")) {
            payloads.findVideoReference(block.getId(), VideoStorage.REFERENCE_BYTES).ifPresent(videos::deleteAfterCommit);
        }
    }

    private ContentBlock pendingUpload(String id, String admin) {
        return blocks.lockPendingUpload(id, admin)
                .orElseThrow(() -> notFound("Upload not found or already attached to a page"));
    }

    private int nextOrder(String menuId) {
        return Math.addExact(blocks.maximumOrder(menuId), 1);
    }

    private Map<String, String> codeDescriptions(String menuId) {
        var descriptions = new HashMap<String, String>();
        for (var comment : comments.findForPage(menuId)) {
            String description = comment.getDescription();
            descriptions.put(comment.getId().source().reference(), description == null ? "" : description);
        }
        return descriptions;
    }

    private void saveCodeDescription(String menuId, String reference, String description) {
        var id = new PageCodeCommentKey(menuId, CodeSourceKey.fromReference(reference));
        comments.save(new UploadedCodeComment(id, description));
    }

    private BlockResponse response(ContentBlock block, String description) {
        String text = block.isCode() ? (description == null ? "" : description) : block.getBody();
        String url = block.isCode() || block.getFileName() == null ? null : "/api/files/" + block.getId();
        String fileName = block.isCode() ? block.codeReference() : block.getFileName();
        return new BlockResponse(block.getId(), block.getMenuId(), block.getType(), text, url,
                block.getSortOrder(), fileName, block.getContentType(), block.getFileSize(), block.getAllowAi(), block.getOpened(),
                block.getLanguageCode());
    }

    private int validatedAllowAi(Integer value) {
        if (value != null && value != 0 && value != 1) throw badRequest("allow_ai must be 0 or 1");
        return value == null ? 0 : value;
    }

    private String validatedBody(String body, String type) {
        if (body.length() > 1_000_000) throw badRequest("Text must be 1,000,000 characters or fewer");
        if (type.equals("text") && body.isBlank()) throw badRequest("Enter text before saving");
        return body;
    }

    private String fileId(String url) {
        if (url == null || url.isBlank()) throw badRequest("Upload a file before creating this block");
        try {
            String path = URI.create(url).getPath();
            var matcher = FILE_PATH.matcher(path == null ? "" : path);
            if (!matcher.matches()) throw new IllegalArgumentException();
            return UUID.fromString(matcher.group(1)).toString();
        } catch (IllegalArgumentException error) { throw badRequest("Use a file uploaded through this website"); }
    }

    private static ResponseStatusException badRequest(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static ResponseStatusException notFound(String message) { return new ResponseStatusException(HttpStatus.NOT_FOUND, message); }

    public record CreateRequest(String type, String body, String fileUrl, String fileName, String contentType, Long fileSize,
                                @JsonProperty("allow_ai") Integer allowAi, @JsonProperty("language_code") String languageCode) {
        public CreateRequest(String type, String body, String fileUrl, String fileName, String contentType, Long fileSize,
                             Integer allowAi) {
            this(type, body, fileUrl, fileName, contentType, fileSize, allowAi, null);
        }
        public CreateRequest(String type, String body, String fileUrl, String fileName, String contentType, Long fileSize) {
            this(type, body, fileUrl, fileName, contentType, fileSize, null, null);
        }
    }
    public record UpdateRequest(String body, String fileUrl, Integer sortOrder, @JsonProperty("allow_ai") Integer allowAi,
                                @JsonProperty("language_code") String languageCode) {
        public UpdateRequest(String body, String fileUrl, Integer sortOrder, Integer allowAi) {
            this(body, fileUrl, sortOrder, allowAi, null);
        }
        public UpdateRequest(String body, String fileUrl, Integer sortOrder) { this(body, fileUrl, sortOrder, null, null); }
    }
    public record MarkdownRequest(String body, String fileName, @JsonProperty("allow_ai") Integer allowAi) {}
    public record UploadResponse(String url, String type, String fileName, String contentType, long fileSize) {}
    public record OpenStateRequest(@JsonProperty("is_opened") Integer isOpened) {}
    public record OpenStateResponse(String id, @JsonProperty("is_opened") int isOpened) {}
    public record BlockResponse(String id, String menuId, String type, String body, String fileUrl, int sortOrder,
                                String fileName, String contentType, long fileSize, @JsonProperty("allow_ai") int allowAi,
                                @JsonProperty("is_opened") int isOpened, @JsonProperty("language_code") String languageCode) {
        public BlockResponse(String id, String menuId, String type, String body, String fileUrl, int sortOrder,
                             String fileName, String contentType, long fileSize, int allowAi, int isOpened) {
            this(id, menuId, type, body, fileUrl, sortOrder, fileName, contentType, fileSize, allowAi, isOpened,
                    LanguageCode.of(allowAi));
        }
        public BlockResponse(String id, String menuId, String type, String body, String fileUrl, int sortOrder,
                             String fileName, String contentType, long fileSize, int allowAi) {
            this(id, menuId, type, body, fileUrl, sortOrder, fileName, contentType, fileSize, allowAi, 1);
        }
        public BlockResponse(String id, String menuId, String type, String body, String fileUrl, int sortOrder,
                             String fileName, String contentType, long fileSize) {
            this(id, menuId, type, body, fileUrl, sortOrder, fileName, contentType, fileSize, 0);
        }
    }
    public record StoredFile(Resource resource, String name, String contentType, String type) {}
    record LegacyPlantUmlSource(String fileName, String source) {}
}
