package com.caokimdo;

import java.util.Map;

import org.json.JSONException;
import org.json.JSONObject;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import software.amazon.awssdk.services.lambda.model.LambdaException;

public class LambdaLoginOrchestrator implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final String TOKEN_GENERATOR = "lambda-tokengenerator";
    private static final String TOKEN_CHECKER = "lambda-tokenchecker";

    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaLoginOrchestrator invoked with path: " + request.getPath());

        String requestBody = request.getBody();

        // Handle warm-up ping
        if ("warmup".equals(requestBody)) {
            logger.log("Warm-up ping");
            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withBody("warm")
                    .withHeaders(Map.of("Content-Type", "text/plain"));
        }

        // Handle missing request body
        if (requestBody == null || requestBody.isBlank())
            return logAndResponseMessageJSON(logger, 400, "Missing request body");

        // Parse the body to ensure it is a valid JSON
        JSONObject jsonBody;
        try {
            jsonBody = new JSONObject(requestBody);
        } catch (JSONException e) {
            return logAndResponseMessageJSON(logger, 400, "Invalid JSON format");
        }

        String email = jsonBody.optString("email").trim();

        // Handle missing "email" in request body
        if (email.isBlank())
            return logAndResponseMessageJSON(logger, 400, "Missing \"email\" in request body");

        String token = jsonBody.optString("token").trim();

        String functionName = null;

        // Set functionName based on token cases
        if (token.isBlank())
            functionName = TOKEN_GENERATOR;
        else
            functionName = TOKEN_CHECKER;

        // Create a payload
        JSONObject body = new JSONObject();
        body.put("email", email);

        if (functionName.equals(TOKEN_CHECKER))
            body.put("token", token);

        JSONObject json = new JSONObject();
        json.put("body", body.toString());

        SdkBytes payload = SdkBytes.fromUtf8String(json.toString());

        // Invoke a Lambda function
        try {
            InvokeRequest invokeRequest = InvokeRequest.builder()
                    .functionName(functionName)
                    .payload(payload)
                    .build();
            InvokeResponse invokeResponse = lambdaClient.invoke(invokeRequest);
            String responseString = invokeResponse.payload().asUtf8String();

            JSONObject responseJson = new JSONObject(responseString);
            int statusCode = responseJson.getInt("statusCode");
            String responseBody = responseJson.getString("body");

            logger.log("Successfully invoked the Lambda function: " + functionName);

            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(statusCode)
                    .withBody(responseBody)
                    .withHeaders(Map.of("Content-Type", "application/json"));
        } catch (LambdaException e) {
            return logAndResponseMessageJSON(logger, e.statusCode(), "Error invoking the Lambda function \"" + functionName + "\": " + e.awsErrorDetails().errorMessage());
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
