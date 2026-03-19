package com.caokimdo;

import java.util.Base64;
import java.util.Map;

import org.json.JSONException;
import org.json.JSONObject;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import software.amazon.awssdk.services.lambda.model.LambdaException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

public class LambdaGetObject implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final String TOKEN_CHECKER = "lambda-tokenchecker";

    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    private static final S3Client s3Client = S3Client.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaGetObject invoked with path: " + request.getPath());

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

        String bucket = jsonBody.optString("bucket").trim();
        String key = jsonBody.optString("key").trim();

        // Handle missing "bucket" in request body
        if (bucket.isBlank())
            return logAndResponseMessage(logger, 400, "Missing \"bucket\" in request body");
        // Handle missing "key" in request body
        if (key.isBlank())
            return logAndResponseMessage(logger, 400, "Missing \"key\" in request body");

        // Check if the object exists & get its Content-Type
        String mimeType = "application/octet-stream";  // Default MIME type
        try {
            // Retrieve only the metadata of the object
            HeadObjectRequest headObjectRequest = HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build();

            mimeType = s3Client.headObject(headObjectRequest).contentType();

            logger.log("Object exists!");
        } catch (S3Exception e) {
            int statusCode = e.statusCode();

            if (statusCode == 403)
                return logAndResponseMessage(logger, statusCode, "Access denied checking the object: " + key);
            else if (statusCode == 404)
                return logAndResponseMessage(logger, statusCode, "Object not found: " + key);
            else
                return logAndResponseMessage(logger, statusCode, "Error checking the object with key \"" + key + "\": " + e.awsErrorDetails().errorMessage());
        }

        // Get the object
        try {
            GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build();
            ResponseBytes<GetObjectResponse> objectBytes = s3Client.getObjectAsBytes(getObjectRequest);
            byte[] data = objectBytes.asByteArray();
            String encodedData = Base64.getEncoder().encodeToString(data);

            logger.log("Successfully retrieved the object with key: " + key);

            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withIsBase64Encoded(true)
                    .withBody(encodedData)
                    .withHeaders(Map.of("Content-Type", mimeType));
        } catch (S3Exception e) {
            return logAndResponseMessage(logger, e.statusCode(), "Error retrieving the object with key \"" + key + "\": " + e.awsErrorDetails().errorMessage());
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
}
