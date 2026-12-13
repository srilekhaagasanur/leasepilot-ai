package com.leasepilot.backend;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

// Lets methods marked @Async run in the background (see RequestProcessor), so a tenant doesn't wait
// for the AI. On by default. The automated tests turn it off (app.async.enabled=false): then the AI
// steps run right away on the same thread, so a test can check the result as soon as the call returns.
@Configuration
@EnableAsync
@ConditionalOnProperty(name = "app.async.enabled", havingValue = "true", matchIfMissing = true)
public class AsyncConfig {
}
