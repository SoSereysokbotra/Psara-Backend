package dev.khmercraft.analytics.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReportParsingTest {

    @Test
    void reportTypes() {
        assertThat(ReportType.parse(" Sales ")).contains(ReportType.SALES);
        assertThat(ReportType.parse("growth")).contains(ReportType.GROWTH);
        assertThat(ReportType.parse("weekly")).isEmpty();
        assertThat(ReportType.parse(null)).isEmpty();
        assertThat(ReportType.SELLERS.fileStem()).isEqualTo("sellers");
    }

    @Test
    void reportFormats() {
        assertThat(ReportFormat.parse("CSV", ReportFormat.JSON)).contains(ReportFormat.CSV);
        assertThat(ReportFormat.parse(null, ReportFormat.JSON)).contains(ReportFormat.JSON);
        assertThat(ReportFormat.parse(" ", ReportFormat.CSV)).contains(ReportFormat.CSV);
        assertThat(ReportFormat.parse("xlsx", ReportFormat.JSON)).isEmpty();
    }
}
