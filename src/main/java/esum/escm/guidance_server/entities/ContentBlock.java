package esum.escm.guidance_server.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

@Entity
@DynamicUpdate
@Table(name = "`CONTENT BLOCKS`")
public class ContentBlock {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "ID", length = 36)
    private String id;
    @Column(name = "MENU_ID", length = 20)
    private String menuId;
    @Column(name = "SORT_ORDER", nullable = false)
    private int sortOrder;
    @Column(name = "TYPE", nullable = false, length = 10)
    private String type;
    @Lob
    @Column(name = "BODY", nullable = false, columnDefinition = "LONGTEXT")
    private String body;
    @Column(name = "FILE_NAME", length = 500)
    private String fileName;
    @Column(name = "CONTENT_TYPE", length = 127)
    private String contentType;
    @Column(name = "FILE_SIZE", nullable = false)
    private long fileSize;
    @Column(name = "CREATED_BY", nullable = false, length = 15)
    private String createdBy;
    @Column(name = "ALLOW_AI", nullable = false)
    private int allowAi;
    // "eng" or "not eng". It follows the same judgment as ALLOW_AI.
    @Column(name = "LANGUAGE_CODE", nullable = false, length = 10)
    private String languageCode = "not eng";
    @Column(name = "IS_OPENED", nullable = false)
    private int opened = 1;

    protected ContentBlock() {}

    public ContentBlock(String type, String body, String createdBy) {
        this.type = type;
        this.body = body;
        this.createdBy = createdBy;
    }

    public void attachTo(String menuId, int sortOrder, String body, int allowAi, String languageCode) {
        this.menuId = menuId;
        this.sortOrder = sortOrder;
        this.body = body;
        this.allowAi = allowAi;
        this.languageCode = languageCode;
        this.opened = 1;
    }

    public void setFile(String name, String type, long size) {
        this.fileName = name;
        this.contentType = type;
        this.fileSize = size;
    }

    public String getId() { return id; }
    public String getMenuId() { return menuId; }
    public String getType() { return type; }
    public String getBody() { return body; }
    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public long getFileSize() { return fileSize; }
    public int getSortOrder() { return sortOrder; }
    public int getAllowAi() { return allowAi; }
    public String getLanguageCode() { return languageCode; }
    public int getOpened() { return opened; }
    public String getCreatedBy() { return createdBy; }

    public void setBody(String body) { this.body = body; }
    public void setAllowAi(int allowAi) { this.allowAi = allowAi; }
    public void setLanguageCode(String languageCode) { this.languageCode = languageCode; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
    public void setOpened(int opened) { this.opened = opened; }

    public boolean isCode() { return "code".equals(type); }

    public String codeReference() { return fileName == null ? body : fileName; }
}
