package br.com.michael.amigosecreto.common.security;

import br.com.michael.amigosecreto.account.Account;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Principal autenticado do organizador exposto pelo Spring Security.
 */
public final class AccountPrincipal implements UserDetails {

    private static final List<GrantedAuthority> AUTHORITIES =
            List.of(new SimpleGrantedAuthority("ROLE_ORGANIZER"));

    private final UUID id;
    private final String name;
    private final String email;
    private final String passwordHash;
    private final boolean emailVerified;

    private AccountPrincipal(
            UUID id,
            String name,
            String email,
            String passwordHash,
            boolean emailVerified) {
        this.id = id;
        this.name = name;
        this.email = email;
        this.passwordHash = passwordHash;
        this.emailVerified = emailVerified;
    }

    public static AccountPrincipal from(Account account) {
        return new AccountPrincipal(
                account.getId(),
                account.getName(),
                account.getEmail(),
                account.getPasswordHash(),
                account.isEmailVerified());
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public boolean isEmailVerified() {
        return emailVerified;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return AUTHORITIES;
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return emailVerified;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AccountPrincipal principal)) {
            return false;
        }
        return id != null && Objects.equals(id, principal.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}
