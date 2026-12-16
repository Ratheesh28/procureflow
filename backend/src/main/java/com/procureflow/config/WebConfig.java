package com.procureflow.config;

import java.time.Duration;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Serves the React production build that is packaged into the application (see the Maven
 * {@code production} profile). In development Vite serves the frontend and none of this is used.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    /** Static files of the React build. */
    public static final String[] PUBLIC_FILES = { "/index.html", "/favicon.svg", "/assets/**" };

    /**
     * The React Router pages (frontend/src/App.jsx). Opening or refreshing one of them returns
     * index.html. Any other unknown path, including a missing API endpoint, is not answered with the app.
     * Add a route here when adding one to the frontend.
     */
    public static final String[] PAGE_ROUTES = {
            "/", "/login", "/dashboard", "/requests", "/requests/new", "/requests/{id:[0-9]+}",
            "/requests/{id:[0-9]+}/edit", "/approvals", "/budgets", "/budget-history" };

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String route : PAGE_ROUTES) {
            registry.addViewController(route).setViewName("forward:/index.html");
        }
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // Vite puts a content hash in every file name under assets/, so a file never changes once published.
        // index.html keeps Spring Security's "no-cache, no-store", so a new release is picked up at once.
        registry.addResourceHandler("/assets/**")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
    }
}
