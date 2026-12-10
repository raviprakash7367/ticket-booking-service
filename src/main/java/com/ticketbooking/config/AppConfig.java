package com.ticketbooking.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {

    /** Injectable clock so hold expiry can be tested deterministically. */
    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public OpenAPI bookingOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Concurrent Ticket Booking Service API")
                .version("1.0.0")
                .description("Seat holds with TTL, double-booking-proof confirmation, "
                        + "idempotency keys and a transactional outbox.")
                .license(new License().name("MIT")));
    }
}
