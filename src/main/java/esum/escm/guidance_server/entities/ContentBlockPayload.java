package esum.escm.guidance_server.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.sql.Blob;

/** Separate the binary column so page and metadata queries never fetch it. */
@Entity
@Table(name = "`CONTENT BLOCKS`")
public class ContentBlockPayload {
    @Id
    @Column(name = "ID", length = 36)
    private String id;
    @Lob
    @Column(name = "CONTENT", columnDefinition = "LONGBLOB")
    private Blob data;

    protected ContentBlockPayload() {}
}
