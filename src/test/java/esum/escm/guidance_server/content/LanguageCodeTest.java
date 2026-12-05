package esum.escm.guidance_server.content;

import esum.escm.guidance_server.entities.ContentBlock;
import esum.escm.guidance_server.menu.MenuScope;
import esum.escm.guidance_server.repositories.ContentBlockPayloadRepository;
import esum.escm.guidance_server.repositories.ContentBlockRepository;
import esum.escm.guidance_server.repositories.UploadedCodeCommentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** LANGUAGE_CODE is "eng" or "not eng". It uses the same judgment as ALLOW_AI. */
class LanguageCodeTest {
    private static final String MENU = "01001001";
    private static final String ADMIN = "fixture-admin";
    private static final String UPLOAD = "123e4567-e89b-12d3-a456-426614174000";
    private MenuScope menus;
    private ContentBlockRepository blocks;
    private ContentService service;

    @BeforeEach
    void setup() {
        menus = mock(MenuScope.class);
        blocks = mock(ContentBlockRepository.class);
        service = new ContentService(menus, blocks, mock(ContentBlockPayloadRepository.class),
                mock(UploadedCodeCommentRepository.class), mock(VideoStorage.class));
        when(menus.requireId(MENU, null, true)).thenReturn(MENU);
        when(blocks.save(any(ContentBlock.class))).thenAnswer(call -> call.getArgument(0));
        when(blocks.findPublishedMenu(any())).thenReturn(Optional.of(MENU));
    }

    @Test
    void writtenContentFollowsAllowAi() {
        assertEquals("eng", service.create(MENU, text("Hello", 1), ADMIN).languageCode());
        assertEquals("not eng", service.create(MENU, text("안녕하세요", 0), ADMIN).languageCode());
        // A request without allow_ai is saved as 0, so it is not marked as English.
        assertEquals("not eng", service.create(MENU, text("Hello", null), ADMIN).languageCode());

        byte[] file = "{}".getBytes(StandardCharsets.UTF_8);
        assertEquals("eng", service.createPlantUml(MENU, null, ADMIN, "a.puml", "@startuml", 1, file).languageCode());
        assertEquals("not eng", service.createPlantUml(MENU, null, ADMIN, "a.puml", "' 한글", 0, file).languageCode());
        assertEquals("eng", service.createMarkdown(MENU, null, ADMIN, "a.md", "# Guide", 1, file).languageCode());
        assertEquals("not eng", service.createMarkdown(MENU, null, ADMIN, "a.md", "# 안내", 0, file).languageCode());
    }

    @Test
    void anImageVideoOrFileUsesTheLanguageCodeOfItsCaption() {
        var english = pendingUpload("image");
        var response = service.create(MENU, media("image", "", null, "eng"), ADMIN);
        // ALLOW_AI of a file block stays 0. Only the language of its caption is saved.
        assertEquals(0, response.allowAi());
        assertEquals("eng", response.languageCode());
        assertEquals("eng", english.getLanguageCode());

        pendingUpload("file");
        assertEquals("not eng", service.create(MENU, media("file", "설명서", null, "not eng"), ADMIN).languageCode());
        // Without language_code the server uses allow_ai, which is 0 here.
        pendingUpload("video");
        assertEquals("not eng", service.create(MENU, media("video", "", null, null), ADMIN).languageCode());
    }

    @Test
    void anUpdateChangesTheLanguageCodeWithTheTextOrTheCaption() {
        var block = published("text");
        service.update("block", new ContentService.UpdateRequest("Hello", null, null, 1), ADMIN);
        assertEquals("eng", block.getLanguageCode());
        service.update("block", new ContentService.UpdateRequest("안녕", null, null, 0), ADMIN);
        assertEquals("not eng", block.getLanguageCode());

        var image = published("image");
        service.update("block", new ContentService.UpdateRequest("A caption", null, null, null, "eng"), ADMIN);
        assertEquals("eng", image.getLanguageCode());
        assertEquals(0, image.getAllowAi());
        // Moving a block does not change its language code.
        service.update("block", new ContentService.UpdateRequest(null, null, 3), ADMIN);
        assertEquals("eng", image.getLanguageCode());
    }

    @Test
    void rejectsOtherLanguageCodesBeforeAnyChange() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.create(MENU, media("image", "", null, "ko"), ADMIN)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.update("block", new ContentService.UpdateRequest("x", null, null, null, "ENG"), ADMIN)).getStatusCode());
        verify(menus, never()).requireId(any(), any(), eq(true));
        verify(blocks, never()).save(any());
    }

    @Test
    void uploadedCodeFollowsTheAllowAiOfItsSource() {
        var existing = new ContentBlock("code", "", ADMIN);
        existing.setFile("pkg.Old", null, 0);
        when(blocks.findByMenuIdAndType(MENU, "code")).thenReturn(List.of(existing));

        service.attachCode(MENU, null, "pkg.Old", null, 1, ADMIN);
        assertEquals("eng", existing.getLanguageCode());
        service.attachCode(MENU, null, "pkg.New", null, 0, ADMIN);
        var saved = ArgumentCaptor.forClass(ContentBlock.class);
        verify(blocks).save(saved.capture());
        assertEquals("not eng", saved.getValue().getLanguageCode());

        service.updateLinkedCodeAllowAi("pkg.Old", 1);
        verify(blocks).updateLinkedAllowAi("pkg.Old", 1, "eng");
        service.updateLinkedCodeAllowAi("pkg.Old", 0);
        verify(blocks).updateLinkedAllowAi("pkg.Old", 0, "not eng");
    }

    @Test
    void theApiReadsAndReturnsLanguageCodeAsJson() throws Exception {
        var content = mock(ContentService.class);
        var auth = mock(ContentAdminClient.class);
        when(auth.requireAdmin("Bearer fixture")).thenReturn(ADMIN);
        var mvc = MockMvcBuilders.standaloneSetup(new ContentController(content))
                .addInterceptors(ContentWebConfiguration.adminInterceptor(auth))
                .setControllerAdvice(new ContentExceptionHandler()).build();
        var block = new ContentService.BlockResponse("block", MENU, "image", "", "/api/files/block", 1,
                "photo.png", "image/png", 3, 0, 1, "eng");
        when(content.create(eq(MENU), argThat(request -> "eng".equals(request.languageCode()) && request.allowAi() == null),
                eq(ADMIN))).thenReturn(block);
        when(content.update(eq("block"), argThat(patch -> "not eng".equals(patch.languageCode())), eq(ADMIN)))
                .thenReturn(new ContentService.BlockResponse("block", MENU, "image", "설명", "/api/files/block", 1,
                        "photo.png", "image/png", 3, 0, 1, "not eng"));

        mvc.perform(post("/api/menus/" + MENU + "/blocks").header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"image\",\"body\":\"\",\"fileUrl\":\"/api/files/block\",\"language_code\":\"eng\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.language_code").value("eng"))
                .andExpect(jsonPath("$.allow_ai").value(0));
        mvc.perform(put("/api/blocks/block").header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"설명\",\"language_code\":\"not eng\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.language_code").value("not eng"));
    }

    private static ContentService.CreateRequest text(String body, Integer allowAi) {
        return new ContentService.CreateRequest("text", body, null, null, null, null, allowAi);
    }

    private static ContentService.CreateRequest media(String type, String caption, Integer allowAi, String languageCode) {
        return new ContentService.CreateRequest(type, caption, "/api/files/" + UPLOAD, null, null, null, allowAi, languageCode);
    }

    private ContentBlock pendingUpload(String type) {
        var upload = new ContentBlock(type, "", ADMIN);
        upload.setFile("upload", "application/octet-stream", 3);
        when(blocks.lockPendingUpload(UPLOAD, ADMIN)).thenReturn(Optional.of(upload));
        return upload;
    }

    private ContentBlock published(String type) {
        var block = new ContentBlock(type, "", ADMIN);
        block.attachTo(MENU, 1, "", 0, "not eng");
        when(blocks.lockPublishedBlock("block", MENU)).thenReturn(Optional.of(block));
        return block;
    }
}
