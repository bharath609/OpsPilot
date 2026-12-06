package com.opspilot.app.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the built React SPA from classpath:/static in single-deployable mode.
 * During development Vite serves the UI and proxies /api to this application.
 */
@Controller
public class SpaController {

    @GetMapping({
            "/", "/login", "/dashboard", "/tickets", "/tickets/**", "/catalog",
            "/sla", "/assets", "/changes", "/knowledge", "/audit", "/admin",
            "/security", "/notifications"
    })
    public String index() {
        return "forward:/index.html";
    }
}
