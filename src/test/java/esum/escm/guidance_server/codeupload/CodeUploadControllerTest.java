package esum.escm.guidance_server.codeupload;

import esum.escm.guidance_server.content.ContentAdminClient;
import esum.escm.guidance_server.content.ContentService;
import esum.escm.guidance_server.entities.JavaCode;
import esum.escm.guidance_server.repositories.JavaCodeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CodeUploadControllerTest {
    private static final String PATH = "/api/menus/01001001/java-codes";
    private static final String ADMIN = "Bearer admin-fixture";
    private static final String JSON = """
            {"class_type":"abstract_class","package":"org.example","class_name":"Upload",
             "imports":"import java.util.List;","code":"  // fixture\\n","language_name":" Java ",
             "description":"Document-specific notes","allow_ai":1}
            """;
    private final ContentAdminClient auth = mock(ContentAdminClient.class);
    private final ContentService blocks = mock(ContentService.class);
    private final JavaCodeRepository sources = mock(JavaCodeRepository.class);
    private MockMvc mvc;

    @BeforeEach void setup() {
        when(auth.requireAdmin(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        when(auth.requireAdmin("Bearer expired")).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        when(auth.requireAdmin("Bearer reader")).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        when(auth.requireAdmin(ADMIN)).thenReturn("admin");
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        mvc = MockMvcBuilders.standaloneSetup(new CodeUploadController(new CodeUploadService(sources, blocks, transactions), auth)).build();
    }

    @Test void bindsSnakeCaseFieldsAndKeepsSourceWhitespace() throws Exception {
        mvc.perform(post(PATH).param("usrTpc", "99").header("Authorization", ADMIN).contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isCreated());
        var saved = ArgumentCaptor.forClass(JavaCode.class);
        verify(sources).saveAndFlush(saved.capture());
        assertEquals(new CodeSourceKey("org.example", "Upload"), saved.getValue().getId());
        assertEquals("abstract_class", saved.getValue().getClassType());
        assertEquals("import java.util.List;", saved.getValue().getImports());
        assertEquals("  // fixture\n", saved.getValue().getCode());
        assertEquals("java", saved.getValue().getLanguageName());
        verify(blocks).attachCode("01001001", "99", "org.example.Upload", "Document-specific notes", 1, "admin");
    }

    @Test void bothWritesRequireAValidAdminSession() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(JSON)).andExpect(status().isUnauthorized());
        mvc.perform(put(PATH).header("Authorization", "Bearer expired").contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).header("Authorization", "Bearer reader").contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isForbidden());
        mvc.perform(put(PATH).header("Authorization", "Bearer reader").contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isForbidden());
        verifyNoInteractions(sources, blocks);
    }

    @Test void rejectsMissingLanguageAndUnconfirmedReplacement() throws Exception {
        mvc.perform(post(PATH).header("Authorization", ADMIN).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.replace(" Java ", "")))
                .andExpect(status().isBadRequest()).andExpect(content().string("Choose a language."));
        mvc.perform(put(PATH).header("Authorization", ADMIN).contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put(PATH).header("Authorization", ADMIN).header("If-Match", "*")
                        .contentType(MediaType.APPLICATION_JSON).content(JSON)).andExpect(status().isBadRequest());
        verifyNoInteractions(sources);
    }

    @Test void includesTheCurrentRevisionInConflictResponses() throws Exception {
        var service = mock(CodeUploadService.class);
        String previous = "a".repeat(64);
        String current = "b".repeat(64);
        String token = '"' + previous + '"';
        when(service.create(eq("01001001"), isNull(), eq("admin"), any()))
                .thenReturn(new CodeUploadService.Result(HttpStatus.CONFLICT, previous));
        when(service.replace(eq("01001001"), isNull(), eq("admin"), any(), eq(token)))
                .thenReturn(new CodeUploadService.Result(HttpStatus.PRECONDITION_FAILED, current));
        var endpoint = MockMvcBuilders.standaloneSetup(new CodeUploadController(service, auth)).build();
        endpoint.perform(post(PATH).header("Authorization", ADMIN).contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.revision").value(previous));
        endpoint.perform(put(PATH).header("Authorization", ADMIN).header("If-Match", token)
                        .contentType(MediaType.APPLICATION_JSON).content(JSON))
                .andExpect(status().isPreconditionFailed()).andExpect(jsonPath("$.revision").value(current));
    }

    @Test void returnsExactSourceByBlockIdWithoutASession() throws Exception {
        var service = mock(CodeUploadService.class);
        String source = "package org.example;\r\n\tclass Upload {}\n";
        when(service.get("source-block")).thenReturn(new CodeUploadService.Source("org.example", "Upload", "class", "java", source));
        var endpoint = MockMvcBuilders.standaloneSetup(new CodeUploadController(service, auth)).build();
        endpoint.perform(get("/api/blocks/source-block/code"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.className").value("Upload"))
                .andExpect(jsonPath("$.code").value(source));
        endpoint.perform(get("/api/java-codes")).andExpect(status().isNotFound());
        verifyNoInteractions(auth);
    }

    @Test void rejectsInvalidStoredReference() throws Exception {
        when(blocks.codeReference("bad-block")).thenReturn("invalid");
        mvc.perform(get("/api/blocks/bad-block/code")).andExpect(status().isNotFound());
        verifyNoInteractions(sources);
    }

    @Test void limitsUtf8SourceBytesAndUnicodeMetadata() {
        assertEquals(HttpStatus.CONTENT_TOO_LARGE, assertThrows(ResponseStatusException.class,
                () -> new CodeUploadRequest(null, "", "example", null, "한".repeat(333_334), "Python", null, null).validated()).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> new CodeUploadRequest(null, "", "🚀".repeat(201), null, "source", "Python", null, null).validated()).getStatusCode());
        assertEquals("🚀".repeat(200),
                new CodeUploadRequest(null, "", "🚀".repeat(200), null, "source", "Python", null, null).validated().className());
    }
}
