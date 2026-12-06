package edu.study.apm.vacancies.application;

import java.sql.SQLException;
import org.h2.tools.Server;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "vacancy.h2.tcp-server.enabled", havingValue = "true")
public class H2TcpServerConfig {
    private static final Logger log = LoggerFactory.getLogger(H2TcpServerConfig.class);

    @Bean(name = "h2TcpServer", initMethod = "start", destroyMethod = "stop")
    public Server h2TcpServer(@Value("${vacancy.h2.tcp-server.port:9092}") int port) throws SQLException {
        log.info("Starting shared H2 TCP server on 127.0.0.1:{}", port);
        return Server.createTcpServer("-tcp", "-tcpPort", String.valueOf(port), "-ifNotExists");
    }

    @Bean
    public static BeanFactoryPostProcessor dataSourceDependsOnH2TcpServer() {
        return new BeanFactoryPostProcessor() {
            @Override
            public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
                if (beanFactory.containsBeanDefinition("dataSource")) {
                    BeanDefinition dataSource = beanFactory.getBeanDefinition("dataSource");
                    String[] existing = dataSource.getDependsOn();
                    if (existing == null || existing.length == 0) {
                        dataSource.setDependsOn("h2TcpServer");
                    } else {
                        String[] merged = new String[existing.length + 1];
                        System.arraycopy(existing, 0, merged, 0, existing.length);
                        merged[existing.length] = "h2TcpServer";
                        dataSource.setDependsOn(merged);
                    }
                }
            }
        };
    }
}
