package com.nhom6.motofix.config;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Maps UTC {@link Instant} entity fields onto legacy {@code TIMESTAMP WITHOUT TIME ZONE}
 * PostgreSQL columns without relying on the JVM default timezone.
 * Not marked {@code autoApply = true} so native {@code TIMESTAMPTZ} columns (e.g. {@code ProviderLocation})
 * continue to bind {@link Instant} directly.
 */
@Converter
public class UtcInstantAttributeConverter implements AttributeConverter<Instant, LocalDateTime> {

    @Override
    public LocalDateTime convertToDatabaseColumn(Instant attribute) {
        return attribute == null ? null : LocalDateTime.ofInstant(attribute, ZoneOffset.UTC);
    }

    @Override
    public Instant convertToEntityAttribute(LocalDateTime dbData) {
        return dbData == null ? null : dbData.toInstant(ZoneOffset.UTC);
    }
}
