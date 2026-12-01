package io.casehub.desiredstate.plugin.runtime.primitives;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.yaml.plugin.api.Execute;
import io.casehub.yaml.plugin.api.Optional;
import io.casehub.yaml.plugin.api.Plugin;
import io.casehub.yaml.plugin.api.Required;
import io.casehub.yaml.plugin.api.Result;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

@Plugin(value = "graphql-call", capability = "desired-state",
        description = "Execute a GraphQL query or mutation over HTTP")
public record GraphqlCallPlugin(
        @Required String url,
        @Required String query,
        @Optional Map<String, Object> variables,
        @Optional Map<String, String> headers,
        @Optional Number timeout) {

    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();

    @Execute
    public Result run(ObjectMapper mapper) {
        try {
            var body = variables != null
                    ? Map.of("query", query, "variables", variables)
                    : Map.of("query", (Object) query);
            String json = mapper.writeValueAsString(body);

            var builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));

            if (headers != null) {
                headers.forEach(builder::header);
            }
            if (timeout != null) {
                builder.timeout(Duration.ofSeconds(timeout.longValue()));
            }

            var response = HTTP_CLIENT.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString());

            return Result.of(Map.of(
                    "status", response.statusCode(),
                    "body", response.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.failed("GraphQL call interrupted");
        } catch (Exception e) {
            return Result.failed("GraphQL call failed: " + e.getMessage());
        }
    }
}
