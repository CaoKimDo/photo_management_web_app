package com.caokimdo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.json.JSONObject;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

public class LambdaTokenGenerator implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final String PARAMETER_NAME = "tokenhashkey";
    private static final String PARAMETER_URL = "http://localhost:2773/systemsmanager/parameters/get/?name=" + PARAMETER_NAME + "&withDecryption=true";

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaTokenGenerator invoked with path: " + request.getPath());

        String requestBody = request.getBody();

        // Handle warm-up ping
        if ("warmup".equals(requestBody)) {
            logger.log("Warm-up ping");
            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withBody("warm")
                    .withHeaders(Map.of("Content-Type", "text/plain"));
        }

        String email = new JSONObject(requestBody).getString("email");
        String key = getTokenHashKey();

        if (key == null)
            return logAndResponseMessageJSON(logger, 500, "Error retrieving the key: " + PARAMETER_NAME);

        String token = generateSecureToken(email, key);

        if (token == null)
            return logAndResponseMessageJSON(logger, 500, "Error generating a token with the email: " + email);

        logger.log("Successfully generated a token with email: " + email);

        JSONObject body = new JSONObject().put("token", token);
        JSONObject json = new JSONObject(body.toString());

        return new APIGatewayProxyResponseEvent()
                .withStatusCode(200)
                .withBody(json.toString())
                .withHeaders(Map.of("Content-Type", "application/json"));
    }
    
    private String getTokenHashKey() {
        try {
            HttpClient httpClient = HttpClient.newHttpClient();

            String awsSessionToken = System.getenv("AWS_SESSION_TOKEN");

            if (awsSessionToken == null)
                return null;

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(PARAMETER_URL))
                    .header("Accept", "application/json")
                    .header("X-Aws-Parameters-Secrets-Token", awsSessionToken)
                    .GET()
                    .build();

            HttpResponse<String> httpResponse = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());

            if (httpResponse.statusCode() != 200)
                return null;

            JSONObject responseJson = new JSONObject(httpResponse.body());
            return responseJson.optJSONObject("Parameter").optString("Value");
        } catch (Exception e) {
            return null;
        }
    }

    private String generateSecureToken(String email, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKeySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(secretKeySpec);

            byte[] token = mac.doFinal(email.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(token);
        } catch (Exception e) {
            return null;
        }
    }

    private APIGatewayProxyResponseEvent logAndResponseMessageJSON(LambdaLogger logger, int statusCode, String message) {
        JSONObject body = new JSONObject().put("message", message);
        JSONObject json = new JSONObject(body.toString());

        logger.log(message);

        return new APIGatewayProxyResponseEvent()
                .withStatusCode(statusCode)
                .withBody(json.toString())
                .withHeaders(Map.of("Content-Type", "application/json"));
    }
}
