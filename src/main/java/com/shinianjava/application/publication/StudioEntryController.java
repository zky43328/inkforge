package com.shinianjava.application.publication;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.beans.factory.annotation.Value;

/** The user entry is the studio. Legacy practice index.html remains directly accessible. */
@Controller
public final class StudioEntryController {
    @GetMapping("/")
    public String home() { return "redirect:/studio.html"; }

    /** Expose only the interaction capability, never model credentials or prompts. */
    @GetMapping("/studio/capabilities")
    @ResponseBody
    public Capabilities capabilities(
            @Value("${deepseek.outline-intent.enabled:false}") boolean enabled,
            @Value("${deepseek.outline-intent.schema-version:v1}") String schemaVersion) {
        return new Capabilities(enabled && "v2".equals(schemaVersion));
    }
    public record Capabilities(boolean conversationalOutlineReview) {}
}
