package dev.khmercraft.analytics.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CsvTest {

    @Test
    void rendersRfc4180WithCrlf() {
        String csv = Csv.render(List.of("name", "gross"), List.of(
                Arrays.asList("Plain", new BigDecimal("1.50")),
                Arrays.asList("Comma, inc", null),
                Arrays.asList("Say \"hi\"", 2),
                Arrays.asList("two\nlines", -3)));
        assertThat(csv).isEqualTo("name,gross\r\nPlain,1.50\r\n\"Comma, inc\",\r\n\"Say \"\"hi\"\"\",2\r\n\"two\nlines\",-3\r\n");
    }

    @Test
    void neutralisesFormulas() {
        assertThat(Csv.cell("=SUM(A1)")).isEqualTo("'=SUM(A1)");
        assertThat(Csv.cell("+1")).isEqualTo("'+1");
        assertThat(Csv.cell("-x")).isEqualTo("'-x");
        assertThat(Csv.cell("@cmd")).isEqualTo("'@cmd");
        assertThat(Csv.cell("=a,b")).isEqualTo("\"'=a,b\"");
        assertThat(Csv.cell(new BigDecimal("-2.00"))).as("a number is not a formula").isEqualTo("-2.00");
        assertThat(Csv.cell("")).isEmpty();
        assertThat(Csv.cell("carriage\rreturn")).isEqualTo("\"carriage\rreturn\"");
    }
}
