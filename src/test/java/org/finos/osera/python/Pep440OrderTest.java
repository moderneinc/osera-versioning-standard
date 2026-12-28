package org.finos.osera.python;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class Pep440OrderTest {

    @ParameterizedTest(name = "{0} < {1}")
    @CsvSource({
      "1.4.1,              1.4.1+osera.1",
      "1.4.1+osera.1,      1.4.1+osera.2",
      "1.4.1+osera.2,      1.4.1+osera.10",
      "1.4.1+osera.10,     1.4.2",
      "1.4.1+osera.2,      1.4.1+zenith.1",
      "1.4.1+aardvark.1,   1.4.1+osera.5",
      "1.4.1+osera,        1.4.1+osera.1",
      "1.4.1+osera.abc,    1.4.1+osera.1",
      "1.4.1,              1.4.1.post1",
      "1.4.1+zenith.1,     1.4.1.post1+osera",
      "1.4.1.post1,        1.4.1.post1+osera",
      "1.4.1.post1+osera,  1.4.1.post2+osera",
      "1.4.9,              1.4.10",
      "1.4,                1.4.0.1",
      "1.4.1+osera.1,      1.4.2rc1",
      "1.4.2a1,            1.4.2b1",
      "1.4.2b1,            1.4.2rc1",
      "1.4.2rc1,           1.4.2rc2",
      "1.4.2rc2,           1.4.2",
      "1.9.0,              1!1.4.1",
      "1!1.4.1,            1!1.4.1+osera.1",
      "1!1.4.1+osera.1,    1!1.4.2",
      "1.4.1+cpu,          1.4.1+cpu.osera.1",
      "1.4.1+cpu.osera.1,  1.4.2+cpu",
      "1.4.1.post1+osera.1, 1.4.1.post2",
      "1.4.1+cpu.osera.1,  1.4.1.post1+cpu.osera",
      "1.4.1.post1+cpu.osera, 1.4.2+cpu"
    })
    void ordersAsPep440Does(String lower, String higher) {
        assertThat(Pep440Order.INSTANCE.compare(lower, higher)).isNegative();
        assertThat(Pep440Order.INSTANCE.compare(higher, lower)).isPositive();
    }

    @Test
    void treatsTrailingZerosAsEqual() {
        assertThat(Pep440Order.INSTANCE.compare("1.4", "1.4.0")).isZero();
    }

    @Test
    void refusesWhatTheSchemesDoNotProduce() {
        assertThatIllegalArgumentException().isThrownBy(() -> Pep440Order.INSTANCE.compare("1.4.1.dev1", "1.4.1"));
    }
}
