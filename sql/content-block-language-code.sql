-- Apply before starting a guidance_server build that saves LANGUAGE_CODE.
-- The old build keeps working after this script, because the new column has a default value.
ALTER TABLE `CONTENT BLOCKS`
    ADD COLUMN LANGUAGE_CODE VARCHAR(10) NOT NULL DEFAULT 'not eng' AFTER ALLOW_AI,
    ADD CONSTRAINT CK_CONTENT_BLOCK_LANGUAGE_CODE CHECK (LANGUAGE_CODE IN ('eng', 'not eng'));

-- Old rows: use the result that ALLOW_AI already holds (1 means only ASCII and emojis).
-- UPDATED_AT = UPDATED_AT keeps the old time of each row.
UPDATE `CONTENT BLOCKS` SET LANGUAGE_CODE = 'eng', UPDATED_AT = UPDATED_AT WHERE ALLOW_AI = 1;

-- Old images, videos and files have no ALLOW_AI judgment. Judge their caption.
-- A caption with only ASCII has the same length in bytes and in characters. An empty caption is 'eng'.
UPDATE `CONTENT BLOCKS` SET LANGUAGE_CODE = 'eng', UPDATED_AT = UPDATED_AT
WHERE TYPE IN ('image', 'video', 'file') AND OCTET_LENGTH(BODY) = CHAR_LENGTH(BODY);
