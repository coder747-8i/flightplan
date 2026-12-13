# An Android 15 emulator for testing the app headless (needs /dev/kvm). See android/tools/emulator.sh.
FROM ghcr.io/cirruslabs/android-sdk:36
RUN sdkmanager --install "emulator" "system-images;android-35;default;x86_64" > /dev/null \
 && echo no | avdmanager create avd -n test -k "system-images;android-35;default;x86_64" -d pixel_7 \
 && apt-get update -qq && apt-get install -y -qq --no-install-recommends libpulse0 libnss3 libxcomposite1 libxcursor1 libxdamage1 libxi6 libxtst6 libgl1 > /dev/null \
 && rm -rf /var/lib/apt/lists/*
