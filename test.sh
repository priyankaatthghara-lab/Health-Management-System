#!/usr/bin/env bash
set -euo pipefail
mkdir -p out out-test
find src -name "*.java" > sources.txt
javac -cp "lib/h2-2.2.224.jar" -d out @sources.txt
rm -f sources.txt
find test -name "*.java" > test-sources.txt
javac -cp "out:lib/h2-2.2.224.jar" -d out-test @test-sources.txt
rm -f test-sources.txt
java -cp "out-test:out:lib/h2-2.2.224.jar" com.lifelink.LifeLinkTestSuite
