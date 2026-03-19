package com.caokimdo;

import java.util.Map;

import org.json.JSONObject;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

public class LambdaDeleteObject implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final S3Client s3Client = S3Client.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaDeleteObject invoked with path: " + request.getPath());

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
        String key = jsonBody.getString("key");

        // Check if the object exists
        try {
            // Retrieve only the metadata of the object
            HeadObjectRequest headObjectRequest = HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build();

            s3Client.headObject(headObjectRequest);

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

        // Delete the object
        try {
            DeleteObjectRequest deleteObjectRequest = DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build();
            s3Client.deleteObject(deleteObjectRequest);

            return logAndResponseMessage(logger, 200, "Successfully deleted the object with key: " + key);
        } catch (S3Exception e) {
            return logAndResponseMessage(logger, e.statusCode(), "Error deleting the object with key \"" + key + "\": " + e.awsErrorDetails().errorMessage());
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
