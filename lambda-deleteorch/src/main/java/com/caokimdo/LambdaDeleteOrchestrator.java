package com.caokimdo;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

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

public class LambdaDeleteOrchestrator implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final String TOKEN_CHECKER = "lambda-tokenchecker";
    private static final String DELETE_PHOTOS_TABLE = "lambda-deletephotostable";
    private static final String DELETE_OBJ = "lambda-deleteobj";
    private static final String DELETE_OBJ_RESIZED = DELETE_OBJ + "(resized)";

    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaDeleteOrchestrator invoked with path: " + request.getPath());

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
            return logAndResponseMessage(logger, 400, "Missing request body");

        // Parse the body to ensure it is a valid JSON
        JSONObject jsonBody;
        try {
            jsonBody = new JSONObject(requestBody);
        } catch (JSONException e) {
            return logAndResponseMessage(logger, 400, "Invalid JSON format");
        }

        String email = jsonBody.optString("email").trim();
        String token = jsonBody.optString("token").trim();

        // Handle missing "email" in request body
        if (email.isBlank())
            return logAndResponseMessage(logger, 400, "Missing \"email\" in request body");
        // Handle missing "token" in request body
        if (token.isBlank())
            return logAndResponseMessage(logger, 400, "Missing \"token\" in request body");

        String tokenCheckerResponse = invokeTokenChecker(email, token, logger);

        if (tokenCheckerResponse.equals("false"))
            return logAndResponseMessage(logger, 401, "Invalid credentials provided");
        else if (!tokenCheckerResponse.equals("true"))
            return logAndResponseMessage(logger, 500, "Error validating credentials");

        // Invoke the Lambda functions asynchronously (in parallel) using CompletableFuture
        CompletableFuture<Boolean> deletePhotosTable = CompletableFuture.supplyAsync(() -> {
            SdkBytes payload = generatePayload(DELETE_PHOTOS_TABLE, jsonBody, logger);
            return invokeLambdaFunction(DELETE_PHOTOS_TABLE, payload , logger);
        });
        CompletableFuture<Boolean> deleteObject = CompletableFuture.supplyAsync(() -> {
            SdkBytes payload = generatePayload(DELETE_OBJ, jsonBody, logger);
            return invokeLambdaFunction(DELETE_OBJ, payload, logger);
        });
        CompletableFuture<Boolean> deleteResizedObject = CompletableFuture.supplyAsync(() -> {
            SdkBytes payload = generatePayload(DELETE_OBJ_RESIZED, jsonBody, logger);
            return invokeLambdaFunction(DELETE_OBJ, payload, logger);
        });

        CompletableFuture.allOf(deletePhotosTable, deleteObject, deleteResizedObject).join();  // Wait for all to complete

        // Collect results
        boolean deletePhotosTableResult = deletePhotosTable.join();
        boolean deleteObjectResult = deleteObject.join();
        boolean deleteResizedObjectResult = deleteResizedObject.join();

        // Determine overall success & respond accordingly
        if (deletePhotosTableResult && deleteObjectResult && deleteResizedObjectResult)
            return logAndResponseMessage(logger, 200, "Successfully invoked all Lambda functions to delete the object.");
        else {
            String errorMessage = "Error invoking the following Lambda function(s):";

            if (!deletePhotosTableResult)
                errorMessage += " " + DELETE_PHOTOS_TABLE;
            if (!deleteObjectResult)
                errorMessage += " " + DELETE_OBJ;
            if (!deleteResizedObjectResult)
                errorMessage += " " + DELETE_OBJ_RESIZED;

            return logAndResponseMessage(logger, 500, errorMessage);
        }
    }

    private APIGatewayProxyResponseEvent logAndResponseMessage(LambdaLogger logger, int statusCode, String message) {
        logger.log(message);
        return new APIGatewayProxyResponseEvent()
                .withStatusCode(statusCode)
                .withBody(message)
                .withHeaders(Map.of("Content-Type", "text/plain"));
    }

    private String invokeTokenChecker(String email, String token, LambdaLogger logger) {
        // Create a payload
        JSONObject body = new JSONObject();
        body.put("email", email);
        body.put("token", token);
        JSONObject json = new JSONObject();
        json.put("body", body.toString());

        SdkBytes payload = SdkBytes.fromUtf8String(json.toString());

        // Invoke TOKEN_CHECKER
        try {
            InvokeRequest invokeRequest = InvokeRequest.builder()
                    .functionName(TOKEN_CHECKER)
                    .payload(payload)
                    .build();
            InvokeResponse invokeResponse = lambdaClient.invoke(invokeRequest);
            String responseString = invokeResponse.payload().asUtf8String();

            JSONObject responseJson = new JSONObject(responseString);
            JSONObject responseBodyJson = new JSONObject(responseJson.getString("body"));
            String message = responseBodyJson.getString("message");

            logger.log("Response from the Lambda function \"" + TOKEN_CHECKER + "\": " + message);

            return message;
        } catch (LambdaException e) {
            String errorMessage = "Error invoking the Lambda function \"" + TOKEN_CHECKER + "\": " + e.awsErrorDetails().errorMessage();

            logger.log(errorMessage);

            return errorMessage;
        }
    }

    private SdkBytes generatePayload(String functionName, JSONObject jsonBody, LambdaLogger logger) {
        JSONObject body = new JSONObject();

        switch (functionName) {
            case DELETE_OBJ:  // Fall-through to include the key
                String bucket = jsonBody.optString("bucket").trim();

                // Handle missing "bucket" in request body
                if (bucket.isBlank()) {
                    logger.log("Missing \"bucket\" in request body");
                    return null;
                }

                body.put("bucket", bucket);
            case DELETE_PHOTOS_TABLE:
                String key = jsonBody.optString("key").trim();

                // Handle missing "key" in request body
                if (key.isBlank()) {
                    logger.log("Missing \"key\" in request body");
                    return null;
                }

                body.put("key", key);

                break;
            case DELETE_OBJ_RESIZED:
                String resizedBucket = "resized-" + jsonBody.optString("bucket").trim();
                String resizedKey = "resized-" + jsonBody.optString("key").trim();

                // Handle missing "bucket" in request body
                if (resizedBucket.isBlank()) {
                    logger.log("Missing \"bucket\" in request body");
                    return null;
                }
                // Handle missing "key" in request body
                if (resizedKey.isBlank()) {
                    logger.log("Missing \"key\" in request body");
                    return null;
                }

                body.put("bucket", resizedBucket);
                body.put("key", resizedKey);

                break;
            default:
                return null;
        }

        JSONObject json = new JSONObject();
        json.put("body", body.toString());

        return SdkBytes.fromUtf8String(json.toString());
    }

    private boolean invokeLambdaFunction(String functionName, SdkBytes payload, LambdaLogger logger) {
        if (payload == null) {
            logger.log("Error with the payload for the Lambda function: " + functionName);
            return false;
        }

        try {
            InvokeRequest invokeRequest = InvokeRequest.builder()
                    .functionName(functionName)
                    .payload(payload)
                    .build();
            InvokeResponse invokeResponse = lambdaClient.invoke(invokeRequest);
            String responseString = invokeResponse.payload().asUtf8String();

            JSONObject responseJson = new JSONObject(responseString);
            String body = responseJson.optString("body");

            if (body.contains("Successfully")) {
                logger.log("Successfully invoked the Lambda function: " + functionName);
                return true;
            } else {
                logger.log("The Lambda function \"" + functionName + "\" returned an error: " + body);
                return false;
            }
        } catch (LambdaException e) {
            logger.log("Error invoking the Lambda function \"" + functionName + "\": " + e.awsErrorDetails().errorMessage());
            return false;
        }
    }
}
