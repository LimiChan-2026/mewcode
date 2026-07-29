package com.mewcode.memory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record UpdateAction(String action, String level, String type, String title,
                           String slug, String content, String filename) { }
