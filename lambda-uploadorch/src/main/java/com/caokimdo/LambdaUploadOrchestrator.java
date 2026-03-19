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

public class LambdaUploadOrchestrator implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final String TOKEN_CHECKER = "lambda-tokenchecker";
    private static final String INSERT_PHOTOS_TABLE = "lambda-insertphotostable";
    private static final String UPLOAD_OBJ = "lambda-uploadobj";
    private static final String RESIZER = "lambda-resizer";

    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaUploadOrchestrator invoked with path: " + request.getPath());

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
        CompletableFuture<Boolean> insertPhotosTable = CompletableFuture.supplyAsync(() -> {
            SdkBytes payload = generatePayload(INSERT_PHOTOS_TABLE, jsonBody, logger);
            return Boolean.parseBoolean(invokeLambdaFunction(INSERT_PHOTOS_TABLE, payload , logger));
        });
        CompletableFuture<Boolean> uploadObject = CompletableFuture.supplyAsync(() -> {
            SdkBytes payload = generatePayload(UPLOAD_OBJ, jsonBody, logger);
            return Boolean.parseBoolean(invokeLambdaFunction(UPLOAD_OBJ, payload, logger));
        });
        CompletableFuture<Boolean> resizer = CompletableFuture.supplyAsync(() -> {
            SdkBytes payload = generatePayload(RESIZER, jsonBody, logger);
            return invokeLambdaFunction(RESIZER, payload, logger);
        }).thenApply(resizedImage -> {
            String sourceBucket = jsonBody.optString("bucket").trim();
            String sourceKey = jsonBody.getString("key").trim();

            // Prefix the bucket name & the key with "resized-"
            String destinationBucket = "resized-" + sourceBucket;
            String destinationKey = "resized-" + sourceKey;

            // Create a payload for the Lambda function UPLOAD_OBJ
            JSONObject body = new JSONObject();
            body.put("bucket", destinationBucket);
            body.put("key", destinationKey);
            body.put("content", resizedImage);
            JSONObject json = new JSONObject();
            json.put("body", body.toString());

            // Handle missing "bucket" in request body
            if (sourceBucket.isBlank()) {
                logger.log("Missing \"bucket\" in request body");
                json = null;
            }

            SdkBytes payload = SdkBytes.fromUtf8String(json.toString());
            return Boolean.parseBoolean(invokeLambdaFunction(UPLOAD_OBJ, payload, logger));
        });

        CompletableFuture.allOf(insertPhotosTable, uploadObject, resizer).join();  // Wait for all to complete

        // Collect results
        boolean insertResult = insertPhotosTable.join();
        boolean uploadResult = uploadObject.join();
        boolean resizeResult = resizer.join();

        // Determine overall success & respond accordingly
        if (insertResult && uploadResult && resizeResult)
            return logAndResponseMessage(logger, 200, "Successfully invoked all Lambda functions to upload the new object.");
        else {
            String errorMessage = "Error invoking the following Lambda function(s):";

            if (!insertResult)
                errorMessage += " " + INSERT_PHOTOS_TABLE;
            if (!uploadResult)
                errorMessage += " " + UPLOAD_OBJ;
            if (!resizeResult)
                errorMessage += " " + RESIZER;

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

        String key = jsonBody.optString("key").trim();

        // Handle missing "key" in request body
        if (key.isBlank()) {
            logger.log("Missing \"key\" in request body");
            return null;
        }

        body.put("key", key);

        switch (functionName) {
            case INSERT_PHOTOS_TABLE:
                String description = jsonBody.optString("description").trim();
                String email = jsonBody.optString("email").trim();

                // Handle missing "description" in request body
                if (description.isBlank())
                    logger.log("Missing \"description\" in request body");
                // Handle missing "email" in request body
                if (email.isBlank()) {
                    logger.log("Missing \"email\" in request body");
                    return null;
                }

                body.put("description", description);
                body.put("email", email);
                
                break;
            case UPLOAD_OBJ:  // Fall-through to include the content
                String bucket = jsonBody.optString("bucket").trim();

                // Handle missing "bucket" in request body
                if (bucket.isBlank()) {
                    logger.log("Missing \"bucket\" in request body");
                    return null;
                }

                body.put("bucket", bucket);
            case RESIZER:
                String content = jsonBody.optString("content").trim();

                // Handle missing "content" in request body
                if (content.isBlank()) {
                    logger.log("Missing \"content\" in request body");
                    return null;
                }

                body.put("content", content);

                break;
            default:
                return null;
        }

        JSONObject json = new JSONObject();
        json.put("body", body.toString());

        return SdkBytes.fromUtf8String(json.toString());
    }

    private String invokeLambdaFunction(String functionName, SdkBytes payload, LambdaLogger logger) {
        if (payload == null) {
            logger.log("Error with the payload for the Lambda function: " + functionName);
            return "false";
        }

        try {
            InvokeRequest invokeRequest = InvokeRequest.builder()
                    .functionName(functionName)
                    .payload(payload)
                    .build();
            InvokeResponse invokeResponse = lambdaClient.invoke(invokeRequest);
            String responseString = invokeResponse.payload().asUtf8String();

            JSONObject responseJson = new JSONObject(responseString);
            String body = responseJson.getString("body");

            if (functionName.equals(RESIZER))
                return body;
            else if (body.contains("Successfully")) {
                logger.log("Successfully invoked the Lambda function: " + functionName);
                return "true";
            } else {
                logger.log("The Lambda function \"" + functionName + "\" returned an error: " + body);
                return "false";
            }
        } catch (LambdaException e) {
            logger.log("Error invoking the Lambda function \"" + functionName + "\": " + e.awsErrorDetails().errorMessage());
            return "false";
        }
    }
}
