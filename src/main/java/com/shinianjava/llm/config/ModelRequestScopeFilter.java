package com.shinianjava.llm.config;

import com.shinianjava.llm.ModelClient;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

@Component
public final class ModelRequestScopeFilter extends OncePerRequestFilter {
    private final ModelClient model;
    public ModelRequestScopeFilter(ModelClient model){this.model=model;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        if(model instanceof ModelRouter router) {
            try(var scope=router.openScope()){chain.doFilter(request,response);}
        } else chain.doFilter(request,response);
    }
}
