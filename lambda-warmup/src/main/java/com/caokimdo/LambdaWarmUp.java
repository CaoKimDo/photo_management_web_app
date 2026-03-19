package com.caokimdo;

import java.util.Map;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;

public class LambdaWarmUp implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        context.getLogger().log("LambdaWarmUp invoked to warm up other Lambda functions.");

        // Warm up the specified Lambda functions
        warmUpLambdaFunction("lambda-handleweb");
        warmUpLambdaFunction("lambda-getobj");
        warmUpLambdaFunction("lambda-entrypoint");
        warmUpLambdaFunction("lambda-tokengenerator");
        warmUpLambdaFunction("lambda-tokenchecker");
        warmUpLambdaFunction("lambda-loginorch");
        warmUpLambdaFunction("lambda-getlistofobj");
        warmUpLambdaFunction("lambda-getphotostable");
        warmUpLambdaFunction("lambda-insertphotostable");
        warmUpLambdaFunction("lambda-uploadobj");
        warmUpLambdaFunction("lambda-resizer");
        warmUpLambdaFunction("lambda-uploadorch");
        warmUpLambdaFunction("lambda-deletephotostable");
        warmUpLambdaFunction("lambda-deleteobj");
        warmUpLambdaFunction("lambda-deleteorch");

        String message = "All specified Lambda functions have been warmed up.";

        context.getLogger().log(message);

        return new APIGatewayProxyResponseEvent()
                .withStatusCode(200)
                .withBody(message)
                .withHeaders(Map.of("Content-Type", "text/plain"));
    }

    private void warmUpLambdaFunction(String functionName) {
        InvokeRequest request = InvokeRequest.builder()
                .functionName(functionName)
                .invocationType("Event")  // Asynchronous invocation
                .payload(SdkBytes.fromUtf8String("{\"body\":\"warmup\"}"))
                .build();
        lambdaClient.invoke(request);
    }
}
