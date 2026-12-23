# Shortcuts for the Android app's common loops. Run `make` (or `make help`) to list them.
#
#   make install-phone          build, install and start on the Pixel (PHONE in local.mk)
#   make login-phone            log the phone's app in with TOKEN from local.mk
#   make run DEVICE=emulator-5554

# Per-machine settings, gitignored. Copy local.mk.example to local.mk.
-include local.mk

ANDROID_HOME ?= $(HOME)/Android/Sdk
ADB          := $(ANDROID_HOME)/platform-tools/adb
AAPT         := $(lastword $(sort $(wildcard $(ANDROID_HOME)/build-tools/*/aapt)))

# The repo lives in Dropbox (design doc 05.09.04, D5): Gradle's caches and build
# output go to ~/.cache instead (build/ is redirected in build.gradle.kts).
CACHE        := $(HOME)/.cache/tools-randoread-android
GRADLE       := ./gradlew --project-cache-dir $(CACHE)/gradle -Pkotlin.project.persistent.dir=$(CACHE)/kotlin

APP_ID       := app.randoread
ACTIVITY     := $(APP_ID)/.MainActivity
APK          := $(CACHE)/build/app/outputs/apk/debug/app-debug.apk

PHONE        ?=
TOKEN        ?=
WIFI_DEVICE  := ADB=$(ADB) scripts/wifi-device.sh

# Both adb and Gradle's connected tasks respect ANDROID_SERIAL.
ifdef DEVICE
export ANDROID_SERIAL := $(DEVICE)
endif

.DEFAULT_GOAL := help

.PHONY: help
help: ## List the available targets
	@grep -hE '^[a-zA-Z_-]+:.*## |^##@' $(MAKEFILE_LIST) | \
		awk 'BEGIN {FS = ":.*## "} \
			/^##@/ {printf "\n\033[1m%s\033[0m\n", substr($$0, 5); next} \
			{printf "  \033[36m%-16s\033[0m %s\n", $$1, $$2}'

##@ 1. Setup

.PHONY: doctor
doctor: ## Check the JDK, SDK tools, local.mk, the phone, and that no build output is in Dropbox
	@javac -version 2>&1 | sed 's/^/ok  /' || echo "!!  no javac: install a JDK 17+"
	@for t in $(ADB) $(AAPT); do \
		if [ -x $$t ]; then echo "ok  $$t"; else echo "!!  missing $$t"; fi; done
	@if [ -f local.mk ]; then echo "ok  local.mk"; else echo "!!  no local.mk: cp local.mk.example local.mk"; fi
	@if [ -n "$(PHONE)" ]; then echo "ok  PHONE = $(PHONE)"; else echo "--  PHONE not set (only needed for *-phone targets)"; fi
	@if [ -n "$(TOKEN)" ]; then echo "ok  TOKEN set"; else echo "--  TOKEN not set (only needed for login-phone)"; fi
	@stray=$$(find . -maxdepth 3 \( -name build -o -name .gradle -o -name .kotlin \) -type d -not -path './gradle/*'); \
		if [ -n "$$stray" ]; then echo "!!  build output inside Dropbox, delete it: $$stray"; else echo "ok  no build output inside Dropbox"; fi

##@ 2. Build and test

.PHONY: test
test: ## Run the JVM unit tests (no device needed)
	$(GRADLE) :app:testDebugUnitTest

.PHONY: build
build: ## Build the debug APK
	$(GRADLE) :app:assembleDebug
	@echo "APK: $(APK)"

.PHONY: icons
icons: ## Regenerate the launcher icon from ../static/icon-maskable-512.png (needs Pillow)
	python3 scripts/icons.py

.PHONY: clean
clean: ## Delete the build output in ~/.cache
	rm -rf $(CACHE)/build

##@ 3. Device

.PHONY: install
install: build ## Build and install the debug APK (DEVICE= to pick one)
	$(ADB) install -r $(APK)

.PHONY: launch
launch: ## Start the app (already installed)
	$(ADB) shell am start -n $(ACTIVITY)

.PHONY: run
run: install launch ## Build, install and start the app

.PHONY: install-phone
install-phone: ## Connect to the phone (PHONE=), then build, install and start the app on it
	@test -n "$(PHONE)" || { echo "Set PHONE=<mDNS name>, e.g. in local.mk"; exit 1; }
	@serial=$$($(WIFI_DEVICE) "$(PHONE)") && $(MAKE) --no-print-directory run DEVICE=$$serial

.PHONY: login-phone
login-phone: ## Log the app on the phone in with TOKEN (from local.mk), via the randoread://login deep link
	@test -n "$(PHONE)" -a -n "$(TOKEN)" || { echo "Set PHONE and TOKEN, e.g. in local.mk"; exit 1; }
	@serial=$$($(WIFI_DEVICE) "$(PHONE)") && \
		$(ADB) -s $$serial shell am start -a android.intent.action.VIEW -d "'randoread://login?token=$(TOKEN)'" $(APP_ID) >/dev/null && echo "Sent the login link"

.PHONY: logs
logs: ## Follow the app's logcat output (Ctrl-C to quit)
	$(ADB) logcat --pid=$$($(ADB) shell pidof -s $(APP_ID))

.PHONY: screenshot
screenshot: ## Save a screenshot of the device to ~/.cache/tools-randoread-android/screenshot.png
	@mkdir -p $(CACHE)
	$(ADB) exec-out screencap -p > $(CACHE)/screenshot.png
	@echo "Saved $(CACHE)/screenshot.png"

.PHONY: uninstall
uninstall: ## Remove the app from the device
	$(ADB) uninstall $(APP_ID)

.PHONY: pair
pair: ## Pair with CODE=<six digits> from "Pair device with pairing code" (keep the dialog open)
	@echo "$(CODE)" | grep -qE '^[0-9]{6}$$' || { echo "usage: make pair CODE=123456"; exit 1; }
	@addr=$$($(ADB) mdns services | awk '$$2 == "_adb-tls-pairing._tcp" { print $$3; exit }'); \
		test -n "$$addr" || { echo "No pairing dialog found on the network"; exit 1; }; \
		echo "Pairing with $$addr"; $(ADB) pair $$addr $(CODE)

.PHONY: wifi-devices
wifi-devices: ## List devices advertising wireless debugging, with their mDNS names
	$(ADB) mdns services
