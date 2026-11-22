package esum.escm.guidance_server.entities;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

@Entity
@Table(name = "UPLOADED_CODES_COMMENT")
public class UploadedCodeComment {
    @EmbeddedId
    private PageCodeCommentKey id;
    @Lob
    @Column(name = "`COMMENT`", columnDefinition = "LONGTEXT")
    private String description;

    protected UploadedCodeComment() {}

    public UploadedCodeComment(PageCodeCommentKey id, String description) {
        this.id = id;
        this.description = description;
    }

    public PageCodeCommentKey getId() { return id; }
    public String getDescription() { return description; }
}
