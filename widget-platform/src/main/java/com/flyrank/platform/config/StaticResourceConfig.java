package com.flyrank.platform.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class StaticResourceConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/embed/widget.v1.js")
                .addResourceLocations("classpath:/static/embed/")
                .setCacheControl(CacheControl.maxAge(300, java.util.concurrent.TimeUnit.SECONDS)
                        .cachePublic()
                        .mustRevalidate());
    }
}
