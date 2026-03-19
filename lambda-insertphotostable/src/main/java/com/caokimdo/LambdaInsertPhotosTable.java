package com.caokimdo;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.Map;
import java.util.Properties;

import org.json.JSONObject;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.rds.RdsClient;
import software.amazon.awssdk.services.rds.RdsUtilities;
import software.amazon.awssdk.services.rds.model.GenerateAuthenticationTokenRequest;
import software.amazon.awssdk.services.rds.model.RdsException;

public class LambdaInsertPhotosTable implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final int RDS_INSTANCE_PORT = 3306;

    private static final String RDS_INSTANCE_HOSTNAME = "database-cloud88.cn8m6siys2fn.ap-southeast-1.rds.amazonaws.com";
    private static final String DB_NAME = "ckddb";
    private static final String DB_USER = "CKDoo";
    private static final String JDBC_URL = "jdbc:mysql://" + RDS_INSTANCE_HOSTNAME + ":" + RDS_INSTANCE_PORT + "/" + DB_NAME;

    private static final RdsClient rdsClient = RdsClient.builder()
            .region(Region.AP_SOUTHEAST_1)
            .build();

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaInsertPhotosTable invoked with path: " + request.getPath());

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
        String key = jsonBody.getString("key");
        String description = jsonBody.getString("description");
        String email = jsonBody.getString("email");

        // Insert the object into the table "Photos"
        try {
            Connection connection = DriverManager.getConnection(JDBC_URL, setMySqlConnectionProperties());

            String sql = "INSERT INTO Photos (S3Key, Description, Email) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE Description = VALUES (Description), Email = VALUES (Email)";
            PreparedStatement statement = connection.prepareStatement(sql);
            statement.setString(1, key);
            statement.setString(2, description);
            statement.setString(3, email);

            int rows = statement.executeUpdate();

            if (rows > 0)
                return logAndResponseMessage(logger, 200, "Successfully inserted the object with key: " + key);
            else
                return logAndResponseMessage(logger, 500, "Failed to insert the object with key: " + key);
        } catch (Exception e) {
            return logAndResponseMessage(logger, 500, "Error inserting the object with key \"" + key + "\": " + e.getMessage());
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

    private APIGatewayProxyResponseEvent logAndResponseMessage(LambdaLogger logger, int statusCode, String message) {
        logger.log(message);
        return new APIGatewayProxyResponseEvent()
                .withStatusCode(statusCode)
                .withBody(message)
                .withHeaders(Map.of("Content-Type", "text/plain"));
    }
}
