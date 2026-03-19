package com.caokimdo;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.json.JSONObject;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

public class LambdaResizer implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {
    private static final float MAX_DIMENSION = 100;

    private static final String REGEX = ".*\\.([^.]+)$";
    private static final String JPEG_TYPE = "jpeg";
    private static final String JPG_TYPE = "jpg";
    private static final String PNG_TYPE = "png";

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent request, Context context) {
        LambdaLogger logger = context.getLogger();  // This Lambda function's logger
        logger.log("LambdaResizer invoked with path: " + request.getPath());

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
        String content = jsonBody.getString("content");
        String sourceKey = jsonBody.getString("key");

        try {
            // Image type (file extension) validation & filtering
            Matcher matcher = Pattern.compile(REGEX).matcher(sourceKey);  // Infer the file extension using REGEX
            // If the file name doesn't match the expected pattern, skip processing
            if (!matcher.matches()) {
                logger.log("Unable to infer image type for the key: " + sourceKey);
                return logAndResponseMessage(logger, 200,"Skipped: Unknown image type");
            }
            String imageType = matcher.group(1).toLowerCase();  // Extract the file extension & convert it to lowercase
            // Skip unsupported or non-image files
            if (!imageType.equals(JPEG_TYPE) && !imageType.equals(JPG_TYPE) && !imageType.equals(PNG_TYPE)) {
                logger.log("Skipping non-image object with the key: " + sourceKey);
                return logAndResponseMessage(logger, 200, "Skipped: Not a supported image");
            }

            // Get the image
            byte[] objectBytes = Base64.getDecoder().decode(content.getBytes());  // Decode the base64 content to bytes
            ByteArrayInputStream inputStream = new ByteArrayInputStream(objectBytes);
            BufferedImage sourceImage = ImageIO.read(inputStream);

            // Resize the image
            BufferedImage resizedImage = resizeImage(sourceImage);
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            ImageIO.write(resizedImage, imageType, outputStream);

            String base64Image = Base64.getEncoder().encodeToString(outputStream.toByteArray());  // Convert resized image bytes to Base64

            logger.log("Successfully resized the image: " + sourceKey);

            return new APIGatewayProxyResponseEvent()
                    .withStatusCode(200)
                    .withIsBase64Encoded(true)
                    .withBody(base64Image)
                    .withHeaders(Map.of("Content-Type", "image/" + imageType));
        } catch (Exception e) {
            return logAndResponseMessage(logger, 500, "Error resizing the image \"" + sourceKey + "\": " + e.getMessage());
        }
    }

    private APIGatewayProxyResponseEvent logAndResponseMessage(LambdaLogger logger, int statusCode, String message) {
        logger.log(message);
        return new APIGatewayProxyResponseEvent()
                .withStatusCode(statusCode)
                .withBody(message)
                .withHeaders(Map.of("Content-Type", "text/plain"));
    }

    private BufferedImage resizeImage(BufferedImage sourceImage) {
        int originalWidth = sourceImage.getWidth();
        int originalHeight = sourceImage.getHeight();

        float scalingFactor = Math.min(MAX_DIMENSION / originalWidth, MAX_DIMENSION / originalHeight);

        int newWidth = (int) (originalWidth * scalingFactor);
        int newHeight = (int) (originalHeight * scalingFactor);

        BufferedImage resizedImage = new BufferedImage(newWidth, newHeight, sourceImage.getType());
        Graphics2D graphics2D = resizedImage.createGraphics();

        graphics2D.setPaint(Color.WHITE);
        graphics2D.fillRect(0, 0, newWidth, newHeight);
        graphics2D.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics2D.drawImage(sourceImage, 0, 0, newWidth, newHeight, null);
        graphics2D.dispose();

        return resizedImage;
    }
}
