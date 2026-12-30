package com.example.finance.application.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class DatabaseUserDetailsService implements UserDetailsService {
    private final JdbcTemplate jdbc;

    public DatabaseUserDetailsService(@Qualifier("appJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        try {
            return jdbc.queryForObject(
                "SELECT email, password_hash FROM users WHERE lower(email) = lower(?)",
                (resultSet, rowNumber) -> User.withUsername(resultSet.getString("email"))
                    .password(resultSet.getString("password_hash"))
                    .authorities("AUTHENTICATED")
                    .build(),
                username
            );
        } catch (org.springframework.dao.EmptyResultDataAccessException exception) {
            throw new UsernameNotFoundException("User is not provisioned", exception);
        }
    }
}
