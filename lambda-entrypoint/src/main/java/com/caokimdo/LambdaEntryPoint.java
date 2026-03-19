package com.caokimdo;

import java.util.Map;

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

public class LambdaEntryPoint implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final String DEFAULT_EMAIL = "default@email.com";
    private static final String DEFAULT_TOKEN = "uVkaI4l8pu2q12CT4C8ShCh6ZEwBcZW0su9Jx+/Ga9k=";
    private static final String BUCKET = "web-bucket-cloud88";
    private static final String KEY = "s3-photo-viewer.html";
    private static final String FUNCTION_NAME = "lambda-getobj";

    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaEntryPoint invoked with path: " + request.getPath());

        // Handle warm-up ping
        if ("warmup".equals(request.getBody())) {
            logger.log("Warm-up ping");
            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withBody("warm")
                    .withHeaders(Map.of("Content-Type", "text/plain"));
        }

        // Create a payload
        JSONObject body = new JSONObject();
        body.put("email", DEFAULT_EMAIL);
        body.put("token", DEFAULT_TOKEN);
        body.put("bucket", BUCKET);
        body.put("key", KEY);
        JSONObject json = new JSONObject();
        json.put("body", body.toString());

        SdkBytes payload = SdkBytes.fromUtf8String(json.toString());

        // Invoke the Lambda function
        try {
            InvokeRequest invokeRequest = InvokeRequest.builder()
                    .functionName(FUNCTION_NAME)
                    //.invocationType("Event")  // Asynchronous invocation (By default, it invokes synchronously ("RequestResponse"))
                    .payload(payload)
                    .build();
            InvokeResponse invokeResponse = lambdaClient.invoke(invokeRequest);
            String responseString = invokeResponse.payload().asUtf8String();

            JSONObject responseJson = new JSONObject(responseString);
            int statusCode = responseJson.getInt("statusCode");
            boolean isBase64Encoded = responseJson.optBoolean("isBase64Encoded", false);
            String responseBody = responseJson.getString("body");
            String contentType = responseJson.getJSONObject("headers").getString("Content-Type");

            logger.log("Successfully invoked the Lambda function \"" + FUNCTION_NAME + "\" to retrieve the object with key: " + KEY);

            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(statusCode)
                    .withIsBase64Encoded(isBase64Encoded)
                    .withBody(responseBody)
                    .withHeaders(Map.of("Content-Type", contentType));
        } catch (LambdaException e) {
            String errorMessage = "Error invoking the Lambda function \"" + FUNCTION_NAME + "\": " + e.awsErrorDetails().errorMessage();

            logger.log(errorMessage);

            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(e.statusCode())
                    .withBody(errorMessage)
                    .withHeaders(Map.of("Content-Type", "text/plain"));
        }
    }
}
