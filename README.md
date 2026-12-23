# Java Mini DBMS

A small relational database engine written in Java for COSC 471 Database Principles at Eastern Michigan University.

The program accepts SQL-like commands, stores records in binary table files, and maintains primary-key indexes using a binary search tree. The core Java implementation is the saved course project by Ahmad Atris. This repository adds a source-folder layout, a runnable demonstration, and portfolio documentation.

## Features

- Create and reopen databases and define tables with Integer, Text, and Float columns.
- Insert, select, update, and delete records.
- Reject duplicate primary keys.
- Filter records with comparisons and AND/OR conditions.
- Query multiple tables using comma-separated FROM lists and WHERE conditions.
- Materialize query results with LET and rename table attributes.
- Read command files with INPUT and optionally write their output to a file.
- Persist tables and indexes between program runs.

## Requirements

A Java Development Kit with the `java` and `javac` commands. The project was compiled and exercised with OpenJDK 21.

## Build and run

Open a terminal in the project folder. Compile the five source files, then start the command-line program:

```sh
mkdir build
javac -d build src/Main.java src/Parser.java src/Database.java src/Table.java src/BSTIndex.java
java -cp build Main
```

Each database statement ends with a semicolon. Command names are case-insensitive. Text literals use double quotes.

To run the demonstration, enter this at the `db>` prompt:

```sql
input examples/demo.sql;
```

The demonstration creates a database named `demo`, inserts student records, updates a GPA, rejects a duplicate primary key, creates a derived table, renames its columns, and performs a multi-table query. The final `exit;` saves the database and ends the program.

The duplicate-key attempt intentionally prints:

```text
Error: Primary key constraint: duplicate key 2.
```

The complete demonstration output is in [examples/demo-output.txt](examples/demo-output.txt).

The program writes its databases under `data/` in the current working directory. To inspect the saved records after restarting, enter:

```sql
use demo;
select id,name,gpa from student;
exit;
```

Expected records after the update:

```text
id | name | gpa
1. 1 | Alice | 3.5
2. 2 | Bob | 3.25
```

For another clean demonstration, use a fresh copy of the project folder or choose an unused database name in `examples/demo.sql`. Reopening the existing database only requires `use demo;`.

## Example queries

Create a table and insert a record:

```sql
create database practice;
use practice;
create table student(id integer primary key, name text, gpa float);
insert student values(1, "Alice", 3.50);
select id,name,gpa from student where gpa>=3.0;
```

Create and rename a derived table:

```sql
let passing key id select id,name,gpa from student where gpa>=3.0;
rename passing(studentid,studentname,grade);
select studentid,studentname,grade from passing;
```

Join the tables using the course grammar:

```sql
select name,grade from student,passing where id=studentid;
```

Attribute references in this grammar are unqualified names such as `id` and `studentid`. Use distinct attribute names when querying multiple tables.

## Implementation

| File | Responsibility |
| --- | --- |
| `src/Main.java` | Reads complete statements, runs command files, and manages the command loop. |
| `src/Parser.java` | Tokenizes and parses commands, expressions, and query syntax. |
| `src/Database.java` | Executes database operations, binds query attributes, and evaluates queries. |
| `src/Table.java` | Stores schemas and records using RandomAccessFile, validates values, and updates table data. |
| `src/BSTIndex.java` | Maintains a binary search tree mapping primary keys to record positions and saves or loads indexes. |

The original submission notes are preserved in [docs/coursework-readme.txt](docs/coursework-readme.txt).

## Verification

The following were checked with OpenJDK 21 while preparing this repository:

- Compilation of all five Java source files.
- The complete demonstration, including a multi-table query and renamed attributes.
- Duplicate-key rejection with the expected error message.
- Reopening a database in a new Java process and retrieving its saved records.
- Deleting a selected record and confirming that it disappears from a subsequent query.

The five Java files match the saved course submission. The original course input is included as `examples/course-test-data.txt`. It contains deliberately invalid statements and graduate-only aggregate examples, so errors are expected when running that file.

## Educational scope

The command grammar and data types follow the undergraduate assignment. Text fields store up to 100 characters, WHERE and UPDATE string constants have a 30-character grammar limit, and Float literals allow up to two decimal places. AND is evaluated before OR. Aggregate functions are outside this version's implemented command set.

## Development note

AI assistance was used in the coursework implementation and portfolio preparation.
