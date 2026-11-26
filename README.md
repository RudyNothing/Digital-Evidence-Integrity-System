# Digital Evidence Integrity and Chain-of-Custody Management System

A JavaFX-based desktop application designed to manage digital evidence, verify file integrity, maintain chain-of-custody records, and control access to evidence through role-based permissions.

The system provides a structured approach to registering, storing, verifying, reviewing, and managing digital evidence while maintaining an auditable record of activities performed on each evidence item.

## Key Features

### 1. User Authentication and Role-Based Access Control
- Secure password storage using PBKDF2-HMAC-SHA256 with individual random salts.
- Account registration with administrator approval.
- Three user roles: Administrator, Investigator, and Viewer.
- Role-based permissions for evidence management and access.
- Administrator controls for approving users, assigning roles, and revoking access.

### 2. Digital Evidence Registration
- Register digital evidence by selecting a source file.
- Generate a unique evidence identifier.
- Store a copy of the original file in the local evidence vault.
- Calculate and record the file's SHA-256 hash during registration.
- Maintain evidence metadata and registration records.

### 3. File Integrity Verification
- Verify evidence files using SHA-256 cryptographic hashing.
- Compare the current file hash against its originally recorded hash.
- Identify integrity mismatches and missing evidence files.
- Maintain verification records and corresponding audit entries.

### 4. Evidence Preview and Change Management
- Preview supported image, text, PDF, and Microsoft Office document formats.
- Extract document content using Apache POI and Apache PDFBox.
- Create separate working copies for proposed modifications.
- Submit changes with a reason for review.
- Maintain base and proposed file hashes.
- Allow administrators to approve or reject proposed changes.
- Preserve approved versions as separate snapshots.

### 5. Chain-of-Custody Management
- Record evidence-related activities and custody events.
- Support event types such as RECEIVED, TRANSFERRED, ACCESSED, SEALED, and OTHER.
- Maintain a hash-linked sequence of custody records.
- Verify the integrity of the custody event chain.
- Record access purposes and associated activities.

### 6. Evidence Sealing and Access Control
- Allow administrators to seal and unseal evidence.
- Restrict access to sealed evidence.
- Provide investigator-specific access through administrator-issued grants.
- Allow administrators to revoke previously granted access.

### 7. Reports and Audit Records
- Generate evidence reports in PDF format.
- Generate integrity verification reports in PDF format.
- Export custody records in CSV format.
- Export the evidence register in CSV format.
- Maintain audit records of important system activities.

### 8. Dashboard and Search
- View evidence statistics and sealing status.
- Search evidence using evidence ID, filename, or SHA-256 hash.
- Filter evidence by sealing status.
- Refresh the dashboard to view updated records.

## Technology Stack

| Component | Technology |
|---|---|
| Programming Language | Java 23 |
| Desktop UI Framework | JavaFX 23.0.2 |
| Build and Dependency Management | Apache Maven |
| Database | SQLite |
| Database Connectivity | JDBC |
| Password Hashing | PBKDF2-HMAC-SHA256 |
| File Integrity Verification | SHA-256 |
| Office Document Processing | Apache POI 5.4.1 |
| PDF Processing | Apache PDFBox 3.0.5 |

## Application Architecture

The application follows a modular structure, separating the user interface, database operations, security functionality, and core business logic.

- **MainApp:** Handles the JavaFX interface, navigation, user interactions, and application workflows.
- **Database:** Initialises the SQLite database and its tables.
- **PasswordService:** Handles password hashing and verification.
- **UserService:** Manages authentication, account requests, approvals, roles, and user access.
- **EvidenceService:** Handles evidence registration, file storage, searching, and integrity verification.
- **ChangeService:** Manages proposed evidence modifications, review decisions, and version records.
- **CustodyService:** Manages custody events, hash-chain verification, evidence sealing, and access grants.
- **ReportService:** Generates PDF and CSV reports.

## Project Structure

```text
DigitalEvidenceSystem/
│
├── src/
│   └── main/
│       └── java/
│           └── com/
│               └── evidence/
│                   ├── MainApp.java
│                   │
│                   ├── database/
│                   │   └── Database.java
│                   │
│                   ├── security/
│                   │   └── PasswordService.java
│                   │
│                   └── services/
│                       ├── UserService.java
│                       ├── EvidenceService.java
│                       ├── ChangeService.java
│                       ├── CustodyService.java
│                       └── ReportService.java
│
├── data/                 # Created locally at runtime
├── pom.xml
└── .gitignore
```

## Prerequisites

Before running the application, ensure that the following are installed:

- Java Development Kit (JDK) 23 or later compatible with the project's Java 23 configuration.
- Apache Maven.
- Git (optional, for cloning the repository).

Verify your Java and Maven installations:

```bash
java -version
mvn -version
```

## Installation and Execution

### 1. Clone the Repository

```bash
git clone https://github.com/RudyNothing/Digital-Evidence-Integrity-System.git
```

### 2. Navigate to the Project Directory

```bash
cd Digital-Evidence-Integrity-System
```

### 3. Run the Application

```bash
mvn clean javafx:run
```

Maven will download the required dependencies, compile the application, and launch the JavaFX desktop interface.

## Initial Application Setup

- On the first launch, the application initialises its local SQLite database.
- The first registered account is assigned the Administrator role.
- Subsequent account registrations require administrator approval.
- Once authenticated, users can access functionality according to their assigned roles.

## Data Storage

The application maintains its operational data locally rather than relying on a remote server.

The `data/` directory is used for application data, including:

- `evidence.db` – SQLite database containing user accounts, evidence metadata, custody records, verification results, audit logs, and related information.
- `vault/` – Stored evidence files.
- `proposals/` – Proposed evidence modifications.
- `versions/` – Approved evidence version snapshots.
- `working-copies/` – Separate working copies used during evidence modification.

The `data/` directory is excluded from version control through `.gitignore`. Each local installation maintains its own database and evidence files.

**Important:** Back up the complete `data/` directory together to preserve the relationship between database records and stored evidence files.

## Security Considerations and Limitations

This project is an academic desktop application demonstrating digital evidence integrity verification and chain-of-custody management.

- SHA-256 verification detects changes to stored evidence by comparing its current hash with the recorded baseline.
- Hash-linked custody records help identify modifications or inconsistencies in the recorded event sequence.
- Passwords are stored using PBKDF2-HMAC-SHA256 rather than plaintext.
- Evidence files and database records are stored locally.
- The application does not currently implement encryption at rest or an immutable/WORM evidence vault.
- It does not currently implement a functional public-key digital signature workflow.
- Local database or filesystem tampering by a sufficiently privileged user is not independently prevented.
- Hash verification alone does not establish the authenticity of the original evidence or guarantee its legal admissibility.

The system is intended as an academic prototype and should not be treated as a certified forensic evidence management platform.

## Future Scope

Potential areas for further development include:

- Encryption of stored evidence and sensitive database information.
- Digital signatures using RSA or ECDSA.
- Stronger protection against unauthorised modification of audit records.
- Integration with trusted external timestamping or audit services.
- Optical Character Recognition (OCR) for scanned documents.
- Enhanced forensic reporting and evidence analysis capabilities.
- Secure backup and recovery mechanisms.

## Author

**Rudraksh Bhatia**

Bachelor of Computer Applications (BCA)

Graphic Era (Deemed to be University), Dehradun, India

## License

No open-source license has currently been specified for this repository. All rights are reserved by the author unless a license is added.