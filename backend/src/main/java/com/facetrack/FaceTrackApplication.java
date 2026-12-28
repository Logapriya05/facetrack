package com.facetrack;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FaceTrackApplication {
    public static void main(String[] args) {
        SpringApplication.run(FaceTrackApplication.class, args);
    }
}
