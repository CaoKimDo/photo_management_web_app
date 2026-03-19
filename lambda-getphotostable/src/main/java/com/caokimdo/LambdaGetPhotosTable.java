package com.caokimdo;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.Properties;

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
import software.amazon.awssdk.services.rds.RdsClient;
import software.amazon.awssdk.services.rds.RdsUtilities;
import software.amazon.awssdk.services.rds.model.GenerateAuthenticationTokenRequest;
import software.amazon.awssdk.services.rds.model.RdsException;

public class LambdaGetPhotosTable implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final int RDS_INSTANCE_PORT = 3306;

    private static final String TOKEN_CHECKER = "lambda-tokenchecker";
    private static final String RDS_INSTANCE_HOSTNAME = "database-cloud88.cn8m6siys2fn.ap-southeast-1.rds.amazonaws.com";
    private static final String DB_NAME = "ckddb";
    private static final String DB_USER = "CKDoo";
    private static final String JDBC_URL = "jdbc:mysql://" + RDS_INSTANCE_HOSTNAME + ":" + RDS_INSTANCE_PORT + "/" + DB_NAME;

    private static final LambdaClient lambdaClient = LambdaClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    private static final RdsClient rdsClient = RdsClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaGetPhotosTable invoked with path: " + request.getPath());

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

        // Retrieve data from the table "Photos"
        try {
            Connection connection = DriverManager.getConnection(JDBC_URL, setMySqlConnectionProperties());

            String sql = "SELECT * FROM Photos";
            PreparedStatement preparedStatement = connection.prepareStatement(sql);

            ResultSet resultSet = preparedStatement.executeQuery();

            JSONArray dataArray = new JSONArray();

            while (resultSet.next()) {
                JSONObject data = new JSONObject();
                data.put("S3Key", resultSet.getString("S3Key"));
                data.put("Description", resultSet.getString("Description"));
                data.put("Email", resultSet.getString("Email"));

                dataArray.put(data);
            }

            logger.log("Successfully retrieved " + dataArray.length() + " records from the table \"Photos\"");

            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withBody(dataArray.toString())
                    .withHeaders(Map.of("Content-Type", "application/json"));
        } catch (Exception e) {
            return logAndResponseMessage(logger, 500, "Error retrieving data from the table \"Photos\": " + e.getMessage());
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

    private String generateAuthToken() throws Exception {
        RdsUtilities rdsUtilities = rdsClient.utilities();

        // Generate the authentication token
        try {
            GenerateAuthenticationTokenRequest authenticationTokenRequest = GenerateAuthenticationTokenRequest.builder()
                    .hostname(RDS_INSTANCE_HOSTNAME)
                    .port(RDS_INSTANCE_PORT)
                    .region(Region.AP_SOUTHEAST_1)
                    .username(DB_USER)
                    .build();
            return rdsUtilities.generateAuthenticationToken(authenticationTokenRequest);
        } catch (RdsException e) {
            return e.awsErrorDetails().errorMessage();
        }
    }

    private Properties setMySqlConnectionProperties() throws Exception {
        Properties mysqlConnectionProperties = new Properties();

        mysqlConnectionProperties.setProperty("useSSL", "true");
        mysqlConnectionProperties.setProperty("user", DB_USER);
        mysqlConnectionProperties.setProperty("password", generateAuthToken());

        return mysqlConnectionProperties;
    }
}
