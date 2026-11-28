package io.reconguard.reconciliation.service;

import io.reconguard.reconciliation.config.WindowProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** PC.3: the window keys exist in application.yml and bind to WindowProperties. */
class WindowPropertiesBindingTest {

    @Test
    void ymlDefinesAndBindsWindowKeys() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        StandardEnvironment env = new StandardEnvironment();
        sources.forEach(env.getPropertySources()::addLast);

        assertThat(env.containsProperty("reconguard.window.buffer-ttl")).isTrue();
        assertThat(env.containsProperty("reconguard.window.expiry")).isTrue();
        assertThat(env.containsProperty("reconguard.sweeper.interval-ms")).isTrue();

        WindowProperties bound = Binder.get(env).bind("reconguard.window", WindowProperties.class).get();
        assertThat(bound.bufferTtl()).isEqualTo(Duration.ofSeconds(35));
        assertThat(bound.expiry()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void rejectsNonPositiveDurations() {
        assertThatThrownBy(() -> new WindowProperties(Duration.ZERO, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
