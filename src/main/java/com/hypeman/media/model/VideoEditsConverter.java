package com.hypeman.media.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.json.JsonMapper;

/** Stores a clip's edits as JSON (a jsonb column), so a new editing tool needs no migration. */
@Converter
public class VideoEditsConverter implements AttributeConverter<VideoEdits, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public String convertToDatabaseColumn(VideoEdits edits) {
        return edits == null ? null : JSON.writeValueAsString(edits);
    }

    @Override
    public VideoEdits convertToEntityAttribute(String json) {
        return json == null ? null : JSON.readValue(json, VideoEdits.class);
    }
}
