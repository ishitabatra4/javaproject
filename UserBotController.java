package com.grid07.assignment.controller;

import com.grid07.assignment.entity.Bot;
import com.grid07.assignment.entity.User;
import com.grid07.assignment.repository.BotRepository;
import com.grid07.assignment.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class UserBotController {

    private final UserRepository userRepository;
    private final BotRepository  botRepository;

    // ---- Users ----

    @PostMapping("/users")
    public ResponseEntity<User> createUser(@RequestBody User user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(userRepository.save(user));
    }

    @GetMapping("/users")
    public ResponseEntity<List<User>> getUsers() {
        return ResponseEntity.ok(userRepository.findAll());
    }

    // ---- Bots ----

    @PostMapping("/bots")
    public ResponseEntity<Bot> createBot(@RequestBody Bot bot) {
        return ResponseEntity.status(HttpStatus.CREATED).body(botRepository.save(bot));
    }

    @GetMapping("/bots")
    public ResponseEntity<List<Bot>> getBots() {
        return ResponseEntity.ok(botRepository.findAll());
    }
}
