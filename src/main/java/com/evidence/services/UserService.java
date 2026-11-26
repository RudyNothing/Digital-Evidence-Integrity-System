package com.evidence.services;

import com.evidence.database.Database;
import com.evidence.security.PasswordService;
import java.sql.*;
import java.util.*;
import java.util.Locale;

public class UserService {
    public boolean hasUsers() {
        try (Connection c=Database.getConnection(); Statement s=c.createStatement();
             ResultSet r=s.executeQuery("SELECT COUNT(*) FROM users")) {
            return r.next() && r.getInt(1)>0;
        } catch(SQLException e) { throw new IllegalStateException("Could not check users.",e); }
    }

    public void createInitialAdministrator(String username, char[] password) {
        if (hasUsers()) throw new IllegalStateException("An account already exists.");
        create(username,password,"ADMIN","ACTIVE","INITIAL_ADMIN_CREATED");
    }

    public void requestAccount(String username, char[] password) {
        if (!hasUsers()) throw new IllegalStateException("The initial administrator must be created first.");
        create(username,password,"VIEWER","PENDING","ACCOUNT_REQUESTED");
    }

    private void create(String username, char[] password, String role, String status, String action) {
        String name=normalize(username);
        if (!name.matches("[a-z0-9._-]{3,32}"))
            throw new IllegalArgumentException("Username must be 3–32 characters: letters, numbers, dot, underscore or hyphen.");
        String issue=PasswordService.validateStrength(password);
        if(issue!=null) throw new IllegalArgumentException(issue);
        try(Connection c=Database.getConnection()) {
            c.setAutoCommit(false);
            try {
                int id;
                try(PreparedStatement s=c.prepareStatement(
                    "INSERT INTO users(username,password_hash,role,account_status) VALUES(?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                    s.setString(1,name); s.setString(2,PasswordService.hash(password));
                    s.setString(3,role); s.setString(4,status); s.executeUpdate();
                    try(ResultSet k=s.getGeneratedKeys()) { if(!k.next()) throw new SQLException("Missing generated user ID."); id=k.getInt(1); }
                }
                audit(c,id,action,"Account "+name+" created; status="+status+".");
                c.commit();
            } catch(SQLException e) {
                c.rollback();
                if(e.getMessage()!=null && e.getMessage().toLowerCase(Locale.ROOT).contains("unique"))
                    throw new IllegalArgumentException("That username already exists.");
                throw e;
            } finally { c.setAutoCommit(true); }
        } catch(SQLException e) { throw new IllegalStateException("Could not save account. Username may already exist.",e); }
    }

    public LoginResult authenticate(String username, char[] password) {
        String normalized = normalize(username);
        try (Connection c = Database.getConnection();
             PreparedStatement s = c.prepareStatement(
                     "SELECT user_id, username, password_hash, role, account_status FROM users WHERE username = ?")) {
            s.setString(1, normalized);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return new LoginResult(null, LoginStatus.INVALID_USER);
                }
                String status = r.getString("account_status");
                // Do not reveal whether an existing account has a correct password while it is pending/revoked.
                if ("PENDING".equals(status)) {
                    return new LoginResult(null, LoginStatus.PENDING_APPROVAL);
                }
                if ("REJECTED".equals(status) || "REVOKED".equals(status)) {
                    return new LoginResult(null, LoginStatus.ACCESS_REVOKED);
                }
                if (!PasswordService.verify(password, r.getString("password_hash"))) {
                    return new LoginResult(null, LoginStatus.INVALID_CREDENTIALS);
                }
                User user = new User(r.getInt("user_id"), r.getString("username"), r.getString("role"));
                audit(c, user.id(), "LOGIN_SUCCESS", "User signed in.");
                return new LoginResult(user, LoginStatus.SUCCESS);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not authenticate.", e);
        }
    }

    public enum LoginStatus {
        SUCCESS, INVALID_USER, PENDING_APPROVAL, ACCESS_REVOKED, INVALID_CREDENTIALS
    }

    public record LoginResult(User user, LoginStatus status) {}

    public List<AccountRequest> pendingRequests() {
        List<AccountRequest> list=new ArrayList<>();
        try(Connection c=Database.getConnection(); PreparedStatement s=c.prepareStatement(
            "SELECT user_id,username,created_at FROM users WHERE account_status='PENDING' ORDER BY user_id");
            ResultSet r=s.executeQuery()) {
            while(r.next()) list.add(new AccountRequest(r.getInt(1),r.getString(2),r.getString(3)));
            return list;
        } catch(SQLException e) { throw new IllegalStateException("Could not load requests.",e); }
    }

    public void approve(int id,String role,int adminId) {
        if(!List.of("ADMIN","INVESTIGATOR","VIEWER").contains(role))
            throw new IllegalArgumentException("Invalid access level.");
        try(Connection c=Database.getConnection()) {
            c.setAutoCommit(false);
            try(PreparedStatement s=c.prepareStatement(
                "UPDATE users SET role=?,account_status='ACTIVE' WHERE user_id=? AND account_status='PENDING'")) {
                s.setString(1,role); s.setInt(2,id);
                if(s.executeUpdate()!=1) throw new IllegalStateException("Request is no longer pending.");
                audit(c,adminId,"ACCOUNT_APPROVED","Approved user ID "+id+" with role "+role+"."); c.commit();
            } catch(Exception e) {
                c.rollback();
                if(e instanceof RuntimeException re) throw re;
                throw new IllegalStateException(e);
            } finally { c.setAutoCommit(true); }
        } catch(SQLException e) { throw new IllegalStateException("Could not approve request.",e); }
    }

    public void reject(int id,int adminId) {
        try(Connection c=Database.getConnection()) {
            c.setAutoCommit(false);
            try(PreparedStatement s=c.prepareStatement(
                "UPDATE users SET account_status='REJECTED' WHERE user_id=? AND account_status='PENDING'")) {
                s.setInt(1,id);
                if(s.executeUpdate()!=1) throw new IllegalStateException("Request is no longer pending.");
                audit(c,adminId,"ACCOUNT_REJECTED","Rejected user ID "+id+"."); c.commit();
            } catch(Exception e) {
                c.rollback();
                if(e instanceof RuntimeException re) throw re;
                throw new IllegalStateException(e);
            } finally { c.setAutoCommit(true); }
        } catch(SQLException e) { throw new IllegalStateException("Could not reject request.",e); }
    }

    public List<ManagedUser> activeUsers() {
        List<ManagedUser> list = new ArrayList<>();
        try (Connection c = Database.getConnection();
             PreparedStatement s = c.prepareStatement(
                     "SELECT user_id, username, role, created_at FROM users WHERE account_status='ACTIVE' ORDER BY username");
             ResultSet r = s.executeQuery()) {
            while (r.next()) {
                list.add(new ManagedUser(r.getInt("user_id"), r.getString("username"),
                        r.getString("role"), r.getString("created_at")));
            }
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load active users.", e);
        }
    }

    public void revokeAccess(int targetUserId, int adminId) {
        if (targetUserId == adminId) {
            throw new IllegalArgumentException("You cannot revoke your own active administrator account.");
        }
        try (Connection c = Database.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement update = c.prepareStatement(
                    "UPDATE users SET account_status='REVOKED' WHERE user_id=? AND account_status='ACTIVE'")) {
                update.setInt(1, targetUserId);
                if (update.executeUpdate() != 1) {
                    throw new IllegalStateException("This account is not active or no longer exists.");
                }
                audit(c, adminId, "ACCESS_REVOKED", "Revoked access for user ID " + targetUserId + ".");
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof RuntimeException re) throw re;
                throw new IllegalStateException(e);
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not revoke account access.", e);
        }
    }

    public void changeRole(int targetUserId, String role, int adminId) {
        if (!List.of("ADMIN", "INVESTIGATOR", "VIEWER").contains(role)) throw new IllegalArgumentException("Invalid access level.");
        if (targetUserId == adminId && !"ADMIN".equals(role)) throw new IllegalArgumentException("You cannot demote your own administrator account.");
        try (Connection c = Database.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement s = c.prepareStatement("UPDATE users SET role=? WHERE user_id=? AND account_status='ACTIVE'")) {
                s.setString(1, role); s.setInt(2, targetUserId);
                if (s.executeUpdate() != 1) throw new IllegalStateException("This account is not active or no longer exists.");
                audit(c, adminId, "ROLE_CHANGED", "Changed role for user ID " + targetUserId + " to " + role + ".");
                c.commit();
            } catch (Exception e) { c.rollback(); if (e instanceof RuntimeException re) throw re; throw new IllegalStateException(e); }
            finally { c.setAutoCommit(true); }
        } catch (SQLException e) { throw new IllegalStateException("Could not update account role.", e); }
    }

    private static void audit(Connection c,int id,String action,String details)throws SQLException {
        try(PreparedStatement s=c.prepareStatement("INSERT INTO audit_log(user_id,action,details) VALUES(?,?,?)")) {
            s.setInt(1,id); s.setString(2,action); s.setString(3,details); s.executeUpdate();
        }
    }
    private static String normalize(String s) { return s==null?"":s.trim().toLowerCase(Locale.ROOT); }
    public record User(int id,String username,String role) {}
    public record AccountRequest(int id,String username,String createdAt) {}
    public record ManagedUser(int id, String username, String role, String createdAt) {}
}
