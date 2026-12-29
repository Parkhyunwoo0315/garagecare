package com.hyunu.garagecare.global.config;

import com.hyunu.garagecare.global.auth.AdminAuthorizationInterceptor;
import com.hyunu.garagecare.global.auth.LoginCheckInterceptor;
import com.hyunu.garagecare.global.operations.ReservationWriteInterceptor;
import java.nio.file.Path;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final LoginCheckInterceptor loginCheckInterceptor;
    private final AdminAuthorizationInterceptor adminAuthorizationInterceptor;

    @Value("${garagecare.reservation-gate.directory:}")
    private String gateDirectory;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {

        registry.addInterceptor(loginCheckInterceptor)
                .order(1)
                .addPathPatterns(
                        "/reservations/**",
                        "/vehicles/**",
                        "/mypage",
                        "/mypage/**",
                        "/admin/**"
                );

        registry.addInterceptor(adminAuthorizationInterceptor)
                .order(2)
                .addPathPatterns(
                        "/admin",
                        "/admin/**"
                );

        if (!gateDirectory.isBlank()) {
            registry.addInterceptor(new ReservationWriteInterceptor(Path.of(gateDirectory)))
                    .order(3)
                    .addPathPatterns("/reservations", "/reservations/**",
                                     "/admin/reservations", "/admin/reservations/**");
        }
    }
}
