package com.stocks.order;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * @SpringBootApplication = three annotations in one:
 *   @Configuration            this class may declare @Bean methods
 *   @EnableAutoConfiguration  let Boot configure Tomcat, Jackson, MVC... based on the jars on the classpath
 *   @ComponentScan            find @Component/@Service/@Repository/@RestController in THIS package and below
 * That last point is why this class sits in the root package com.stocks.order.
 */
@SpringBootApplication
@ConfigurationPropertiesScan // registers @ConfigurationProperties records such as ExchangeProperties
public class OrderServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
