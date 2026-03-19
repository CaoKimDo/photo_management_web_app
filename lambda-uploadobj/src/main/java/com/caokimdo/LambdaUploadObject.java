package com.caokimdo;

import java.util.Base64;
import java.util.Map;

import org.json.JSONObject;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

public class LambdaUploadObject implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final S3Client s3Client = S3Client.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaUploadObject invoked with path: " + request.getPath());

        String requestBody = request.getBody();

        // Handle warm-up ping
        if ("warmup".equals(requestBody)) {
            logger.log("Warm-up ping");
            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withBody("warm")
                    .withHeaders(Map.of("Content-Type", "text/plain"));
        }

        JSONObject jsonBody = new JSONObject(requestBody);
        String bucket = jsonBody.getString("bucket");
        String content = jsonBody.getString("content");
        String key = jsonBody.getString("key");

        byte[] objectBytes = Base64.getDecoder().decode(content.getBytes());  // Decode the base64 content to bytes

        // Upload the object
        try {
            PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build();
            s3Client.putObject(putObjectRequest, RequestBody.fromBytes(objectBytes));

            return logAndResponseMessage(logger, 200, "Successfully uploaded the object with key: " + key);
        } catch (S3Exception e) {
            return logAndResponseMessage(logger, e.statusCode(), "Error uploading the object with key \"" + key + "\": " + e.awsErrorDetails().errorMessage());
        }
    }

    private APIGatewayProxyResponseEvent logAndResponseMessage(LambdaLogger logger, int statusCode, String message) {
        logger.log(message);
        return new APIGatewayProxyResponseEvent()
                .withStatusCode(statusCode)
                .withBody(message)
                .withHeaders(Map.of("Content-Type", "text/plain"));
    }
}
