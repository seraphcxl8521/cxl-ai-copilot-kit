JAVA_HOME ?= $(shell if [ -x /opt/homebrew/opt/openjdk@25/bin/java ]; then echo /opt/homebrew/opt/openjdk@25; else echo "$${JAVA_HOME}"; fi)
MVN ?= mvn
PNPM ?= pnpm

.PHONY: help verify build-js test-js build-java test-java install-local clean

help:
	@echo "cxl-ai-copilot-kit 常用命令："
	@echo "  make verify         # 全量构建并执行 JS + Java 测试"
	@echo "  make install-local  # 构建 npm 包并 mvn install 到本机 ~/.m2（供兄弟项目本地联调）"
	@echo "  make build-js       # 构建全部 npm 包"
	@echo "  make build-java     # 编译全部 Java 模块"
	@echo "  make clean          # 清理构建产物"

build-js:
	$(PNPM) install
	$(PNPM) -r run build

test-js:
	$(PNPM) -r run test

build-java:
	JAVA_HOME="$(JAVA_HOME)" $(MVN) -f java/pom.xml test-compile

test-java:
	JAVA_HOME="$(JAVA_HOME)" $(MVN) -f java/pom.xml test

install-local: build-js
	JAVA_HOME="$(JAVA_HOME)" $(MVN) -f java/pom.xml install -DskipTests

verify: build-js test-js test-java

clean:
	$(PNPM) -r run clean || true
	JAVA_HOME="$(JAVA_HOME)" $(MVN) -f java/pom.xml clean
