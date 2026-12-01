package esum.escm.guidance_server.content;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import tools.jackson.databind.json.JsonMapper;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PlantUmlControllerTest {
    private static final int TEN_MIB = 10 * 1024 * 1024;
    private static final String ADMIN = "fixture-admin";
    private static final String PATH = "/api/menus/ADMIN01001001/blocks";
    private static final JsonMapper JSON = new JsonMapper();
    private ContentService content;
    private ContentAdminClient auth;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        content = mock(ContentService.class);
        auth = mock(ContentAdminClient.class);
        when(auth.requireAdmin(isNull())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in"));
        when(auth.requireAdmin("Bearer fixture")).thenReturn(ADMIN);
        mvc = MockMvcBuilders.standaloneSetup(new ContentController(content))
                .addInterceptors(ContentWebConfiguration.adminInterceptor(auth))
                .setControllerAdvice(new ContentExceptionHandler()).build();
    }

    @Test
    void createsSearchableSvgAndKeepsTheExactSource() throws Exception {
        String source = "\uFEFF@startuml\r\nskinparam defaultFontName Arial\r\n"
                + "class \"한글 간격\" as Gateway\r\nGateway --> Manual\r\n@enduml\r\n";
        when(content.createPlantUml(eq("ADMIN01001001"), eq("99"), eq(ADMIN), eq("overview.puml"),
                eq(source), eq(1), any(byte[].class))).thenAnswer(call -> {
            byte[] svg = call.getArgument(6);
            var image = DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder()
                    .parse(new ByteArrayInputStream(svg));
            assertEquals("http://www.w3.org/2000/svg", image.getDocumentElement().getNamespaceURI());
            var label = (Element) image.getElementsByTagNameNS("http://www.w3.org/2000/svg", "text").item(0);
            assertEquals("한글 간격", label.getTextContent());
            assertEquals("spacingAndGlyphs", label.getAttribute("lengthAdjust"));
            return new ContentService.BlockResponse("block", "ADMIN01001001", "plantuml", source,
                    "/api/files/block", 1, "overview.puml", ContentService.SVG_CONTENT_TYPE, svg.length, 1);
        });
        mvc.perform(post(PATH).queryParam("usrTpc", "99").header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(request(source)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("plantuml"))
                .andExpect(jsonPath("$.contentType").value("image/svg+xml"))
                .andExpect(jsonPath("$.body").value(source))
                .andExpect(jsonPath("$.fileUrl").value("/api/files/block"));
    }

    @Test
    void servesSearchableSvgFromLegacySourceAndPreservesThePngFileUrl() throws Exception {
        String source = "@startuml\nAlice -> Bob: Legacy message\n@enduml";
        var png = new ByteArrayResource(new byte[]{1, 2, 3});
        when(content.file("legacy")).thenReturn(new ContentService.StoredFile(
                png, "overview.puml", MediaType.IMAGE_PNG_VALUE, "plantuml"));
        when(content.legacyPlantUmlSource("legacy")).thenReturn(Optional.of(
                new ContentService.LegacyPlantUmlSource("overview.puml", source)));

        mvc.perform(get("/api/files/legacy").queryParam("format", "svg"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/svg+xml"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("overview.svg")))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'none'")))
                .andExpect(xpath("//*[local-name()='text' and .='Legacy message' and @textLength]"
                        + "/@lengthAdjust").string("spacingAndGlyphs"));
        mvc.perform(get("/api/files/legacy"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("overview.png")))
                .andExpect(content().bytes(png.getByteArray()));
        verifyNoInteractions(auth);
    }

    @Test
    void acceptsPlantUmlAtTheTenMebibyteLimit() throws Exception {
        String diagram = "@startuml\nAlice -> Bob: hello\n@enduml\n' ";
        String source = diagram + "x".repeat(TEN_MIB - diagram.length());
        mvc.perform(post(PATH).header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(request(source)))
                .andExpect(status().isOk());
        verify(content).createPlantUml(eq("ADMIN01001001"), isNull(), eq(ADMIN), eq("overview.puml"),
                eq(source), eq(1), any(byte[].class));
    }

    @Test
    void rejectsAnonymousUploadsInvalidSourceAndOversizedFilesBeforeSaving() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content(request("@startuml\nAlice -> Bob: hello\n@enduml")))
                .andExpect(status().isUnauthorized());
        for (String source : new String[]{"just text", "@startuml\nthis is invalid PlantUML\n@enduml",
                "@startuml\nAlice -> Bob\n@enduml\n@startuml\nBob -> Alice\n@enduml"}) {
            mvc.perform(post(PATH).header("Authorization", "Bearer fixture")
                            .contentType(MediaType.APPLICATION_JSON).content(request(source)))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(PATH).header("Authorization", "Bearer fixture")
                        .contentType(MediaType.APPLICATION_JSON).content(request("가".repeat(TEN_MIB / 3 + 1))))
                .andExpect(status().is(413));
        verifyNoInteractions(content);
    }

    private static String request(String source) {
        return JSON.writeValueAsString(Map.of("type", "plantuml", "fileName", "overview.puml",
                "body", source, "allow_ai", 1));
    }
}
