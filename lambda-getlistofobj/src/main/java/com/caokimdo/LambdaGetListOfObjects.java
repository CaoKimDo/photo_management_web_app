package com.caokimdo;

import java.util.List;
import java.util.Map;

import org.json.JSONArray;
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
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

public class LambdaGetListOfObjects implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final String TOKEN_CHECKER = "lambda-tokenchecker";
    private static final String BUCKET_NAME = "bucket-cloud88";

    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    private static final S3Client s3Client = S3Client.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaGetListOfObjects invoked with path: " + request.getPath());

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

        // Get the list of objects
        try {
            ListObjectsV2Request listObjectsV2Request = ListObjectsV2Request.builder()
                    .bucket(BUCKET_NAME)
                    .build();
            ListObjectsV2Response listObjectsV2Response = s3Client.listObjectsV2(listObjectsV2Request);
            List<S3Object> s3ObjectList = listObjectsV2Response.contents();

            JSONArray objectArray = new JSONArray();

            for (S3Object s3Object : s3ObjectList) {
                JSONObject object = new JSONObject();
                object.put("key", s3Object.key());
                object.put("size", s3Object.size() / 1024);  // Convert bytes to kilobytes

                objectArray.put(object);
            }

            logger.log("Successfully retrieved a list of objects in the bucket: " + BUCKET_NAME);

            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withBody(objectArray.toString())
                    .withHeaders(Map.of("Content-Type", "application/json"));
        } catch (S3Exception e) {
            return logAndResponseMessage(logger, e.statusCode(), "Error retrieving a list of objects in the bucket \"" + BUCKET_NAME + "\": " + e.awsErrorDetails().errorMessage());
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
