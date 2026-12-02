package br.com.michael.amigosecreto.common.config;

import org.apache.catalina.session.StandardManager;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WebConfig {

    private static final int MAX_ACTIVE_SESSIONS = 5_000;

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> tomcatSessionLimitCustomizer() {
        return factory -> factory.addContextCustomizers(context -> {
            StandardManager manager = new StandardManager();
            manager.setMaxActiveSessions(MAX_ACTIVE_SESSIONS);
            manager.setPathname(null);
            context.setManager(manager);
        });
    }
}
