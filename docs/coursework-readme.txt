COSC 471 Database Project
Group member: Ahmad Atris

Compile in this folder:
    javac *.java

Run:
    java Main

Enter database commands at db>. End each statement with a semicolon.
To run the supplied test file and save its results:
    input project-test-data.txt > file2.output;

Main.java reads input and handles INPUT.
Parser.java separates tokens and parses commands.
Database.java runs the commands and SELECT queries.
Table.java stores table headers and records using RandomAccessFile.
BSTIndex.java stores keys and record positions in a binary search tree.

Saved databases are in data/. Each table has a .tbl file, and each
keyed table has a separate .idx file. Use USE Dbname; to reopen a database.
Command errors are reported, and the program continues to the next command.

This is the undergraduate version. Graduate-only aggregates are not included.
Keys are unique, as defined in the course notes. A LET result with duplicate
key values is rejected, and no partial table is created.
Text values can hold 100 characters. WHERE and UPDATE string constants have
the grammar's 30-character limit. Stored Float literals have up to two
decimal places. AND is evaluated before OR.

The original test file is unchanged. Its deliberate errors and its final
queries using column names that were already renamed are left unhighlighted
in file3.docx, as required by the submission instructions.
