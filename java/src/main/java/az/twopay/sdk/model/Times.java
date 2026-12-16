package az.twopay.sdk.model;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;

final class Times {
  private Times() {}

  /** RFC 3339 with {@code Z} or an offset (Java 11's {@code Instant.parse} takes only {@code Z}). */
  static Instant parse(String value) {
    return value == null || value.isEmpty() ? null : OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
  }
}
