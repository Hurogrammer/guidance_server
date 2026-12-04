package esum.escm.guidance_server.content;

import esum.escm.guidance_server.entities.ContentBlock;
import esum.escm.guidance_server.menu.MenuScope;
import esum.escm.guidance_server.repositories.ContentBlockPayloadRepository;
import esum.escm.guidance_server.repositories.ContentBlockRepository;
import esum.escm.guidance_server.repositories.UploadedCodeCommentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MarkdownControllerTest {
    private static final String MEMBER = "fixture-reader";
    private static final String PATH = "/api/menus/01001001/markdown";
    private static final JsonMapper JSON = new JsonMapper();
    private ContentService content;
    private ContentAdminClient auth;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        content = mock(ContentService.class);
        auth = mock(ContentAdminClient.class);
        when(auth.requireMember(isNull())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in"));
        when(auth.requireMember("Bearer fixture")).thenReturn(MEMBER);
        mvc = MockMvcBuilders.standaloneSetup(new ContentController(content))
                .addMappedInterceptors(ContentWebConfiguration.MEMBER_PATHS, ContentWebConfiguration.memberInterceptor(auth))
                .setControllerAdvice(new ContentExceptionHandler()).build();
    }

    @Test
    void aMemberSavesTheSourceWithTheDrawnPlantUmlDiagrams() throws Exception {
        String source = """
                # Order flow

                ```plantuml
                Alice -> Bob: Order request
                ```

                ```puml
                @startuml
                this is invalid PlantUML
                @enduml
                ```

                ```mermaid
                graph TD; A-->B;
                ```

                ```java
                class Order {}
                ```
                """;
        when(content.createMarkdown(eq("01001001"), eq("99"), eq(MEMBER), eq("order.md"), eq(source), eq(1), any(byte[].class)))
                .thenAnswer(call -> {
                    byte[] saved = call.getArgument(6);
                    var diagrams = JSON.readTree(saved).get("diagrams");
                    assertEquals(2, diagrams.size());
                    assertEquals("Alice -> Bob: Order request", diagrams.get(0).get("source").asString());
                    assertTrue(diagrams.get(0).get("svg").asString().contains("Order request"));
                    assertEquals("@startuml\nthis is invalid PlantUML\n@enduml", diagrams.get(1).get("source").asString());
                    assertTrue(diagrams.get(1).get("error").asString().contains("PlantUML could not read the diagram"));
                    assertNull(diagrams.get(1).get("svg"));
                    return new ContentService.BlockResponse("block", "01001001", "markdown", source,
                            "/api/files/block", 1, "order.md", MarkdownDiagrams.CONTENT_TYPE, saved.length, 1);
                });
        mvc.perform(post(PATH).queryParam("usrTpc", "99").header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(request("order.md", source)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("markdown"))
                .andExpect(jsonPath("$.body").value(source))
                .andExpect(jsonPath("$.fileUrl").value("/api/files/block"));
        verify(auth, never()).requireAdmin(any());
    }

    @Test
    void rejectsAnonymousUploadsAndWrongFilesBeforeSaving() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(request("order.md", "# Title")))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(request("order.txt", "# Title")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(PATH).header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(request("order.md", " \n")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(PATH).header("Authorization", "Bearer fixture").contentType(MediaType.APPLICATION_JSON)
                        .content(request("order.md", "가".repeat(MarkdownDiagrams.MAX_SOURCE_BYTES / 3 + 1))))
                .andExpect(status().is(413));
        String tooMany = "```plantuml\nAlice -> Bob: %d\n```\n";
        var file = new StringBuilder();
        for (int index = 0; index <= MarkdownDiagrams.MAX_DIAGRAMS; index++) file.append(tooMany.formatted(index));
        mvc.perform(post(PATH).header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(request("order.md", file.toString())))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(content);
    }

    @Test
    void servesTheDrawnDiagramsAsJsonToEveryVisitor() throws Exception {
        byte[] saved = "{\"diagrams\":[]}".getBytes(StandardCharsets.UTF_8);
        when(content.file("block")).thenReturn(new ContentService.StoredFile(
                new ByteArrayResource(saved), "order.md", MarkdownDiagrams.CONTENT_TYPE, "markdown"));
        mvc.perform(get("/api/files/block"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("order.diagrams.json")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(saved));
        verifyNoInteractions(auth);
    }

    @Test
    void aMemberListsAndDeletesOwnMarkdownThroughTheMemberPaths() throws Exception {
        when(content.ownMarkdownIds("01001001", "99", MEMBER)).thenReturn(List.of("block"));
        mvc.perform(get(PATH + "/mine").queryParam("usrTpc", "99").header("Authorization", "Bearer fixture"))
                .andExpect(status().isOk())
                .andExpect(content().json("[\"block\"]"));
        mvc.perform(delete("/api/markdown/block").header("Authorization", "Bearer fixture"))
                .andExpect(status().isNoContent());
        verify(content).deleteOwnMarkdown("block", MEMBER);

        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "You can delete only the Markdown files that you uploaded."))
                .when(content).deleteOwnMarkdown("other", MEMBER);
        mvc.perform(delete("/api/markdown/other").header("Authorization", "Bearer fixture"))
                .andExpect(status().isForbidden())
                .andExpect(content().string("You can delete only the Markdown files that you uploaded."));

        mvc.perform(get(PATH + "/mine")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/markdown/block")).andExpect(status().isUnauthorized());
        verify(content, times(1)).deleteOwnMarkdown("block", MEMBER);
        verify(auth, never()).requireAdmin(any());
    }

    @Test
    void onlyTheUploaderCanDeleteAMarkdownBlock() {
        var menus = mock(MenuScope.class);
        var blocks = mock(ContentBlockRepository.class);
        var service = new ContentService(menus, blocks, mock(ContentBlockPayloadRepository.class),
                mock(UploadedCodeCommentRepository.class), mock(VideoStorage.class));
        var markdown = block("md", "markdown", "reader");
        var text = block("text", "text", "reader");
        var other = block("other", "markdown", "another");
        when(blocks.findPublishedMenu(anyString())).thenReturn(Optional.of("01001001"));
        when(blocks.lockPublishedBlock("md", "01001001")).thenReturn(Optional.of(markdown));
        when(blocks.lockPublishedBlock("text", "01001001")).thenReturn(Optional.of(text));
        when(menus.requireId("01001001", null, false)).thenReturn("01001001");
        when(blocks.findByMenuIdAndType("01001001", "markdown")).thenReturn(List.of(markdown, other));

        assertEquals(List.of("md"), service.ownMarkdownIds("01001001", null, "reader"));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> service.deleteOwnMarkdown("md", "another")).getStatusCode());
        // A member cannot use this path to delete other content, even content with the same uploader name.
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.deleteOwnMarkdown("text", "reader")).getStatusCode());
        verify(blocks, never()).delete(any());

        service.deleteOwnMarkdown("md", "reader");
        verify(blocks).delete(markdown);
        verify(menus, times(3)).requireId("01001001", null, true);
    }

    private static ContentBlock block(String id, String type, String uploader) {
        var block = mock(ContentBlock.class);
        when(block.getId()).thenReturn(id);
        when(block.getType()).thenReturn(type);
        when(block.getCreatedBy()).thenReturn(uploader);
        return block;
    }

    @Test
    void findsPlantUmlCodeBlocksLikeAMarkdownReader() {
        String markdown = "\uFEFF1. Step\r\n\r\n   ```PlantUML title\r\n   @startuml\r\n     A -> B\r\n   @enduml\r\n   ```\r\n"
                + "~~~uml\nC -> D\n```\nstill code\n~~~\n"
                + "````md\n```plantuml\nnot a diagram\n```\n````\n"
                + "Use ```plantuml``` in a sentence.\n"
                + "```puml\nE -> F";
        assertEquals(List.of("@startuml\n  A -> B\n@enduml\n", "C -> D\n```\nstill code\n", "E -> F\n"),
                MarkdownDiagrams.plantUmlSources(markdown));
        assertEquals("@startuml\nA -> B\n@enduml", MarkdownDiagrams.key("\r\n  @startuml \r\n\tA -> B\r@enduml\n\n"));
    }

    @Test
    void aReaderSessionIsAMemberButNotAnAdmin() {
        var builder = RestClient.builder().baseUrl("http://auth.test");
        var server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        var client = new ContentAdminClient(builder.build());
        String reader = "{\"username\":\"reader\",\"admin\":false,\"expiresAt\":\"2099-01-01T00:00:00Z\"}";
        String expired = "{\"username\":\"reader\",\"admin\":false,\"expiresAt\":\"2000-01-01T00:00:00Z\"}";
        server.expect(requestTo("http://auth.test/api/auth/me")).andRespond(withSuccess(reader, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://auth.test/api/auth/me")).andRespond(withSuccess(reader, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://auth.test/api/auth/me")).andRespond(withSuccess(expired, MediaType.APPLICATION_JSON));

        assertEquals("reader", client.requireMember("Bearer reader-session"));
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(ResponseStatusException.class, () -> client.requireAdmin("Bearer reader-session")).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> client.requireMember("Bearer expired-session")).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED,
                assertThrows(ResponseStatusException.class, () -> client.requireMember(null)).getStatusCode());
        server.verify();
    }

    private static String request(String fileName, String source) {
        return JSON.writeValueAsString(Map.of("fileName", fileName, "body", source, "allow_ai", 1));
    }
}
