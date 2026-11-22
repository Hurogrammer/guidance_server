package esum.escm.guidance_server.entities;

import esum.escm.guidance_server.codeupload.CodeSourceKey;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;

import java.io.Serializable;

@Embeddable
public record PageCodeCommentKey(
        @Column(name = "MENU_ID", nullable = false, length = 20) String menuId,
        @Embedded
        @AttributeOverride(name = "className", column = @Column(name = "`CLASS`", nullable = false, length = 200))
        CodeSourceKey source) implements Serializable {}
