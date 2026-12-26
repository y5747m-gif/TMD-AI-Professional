gradle-wrapper.jar is not stored in this tree.

Android Studio recreates it when the project is opened.
If you already have Gradle installed:

    gradle wrapper --gradle-version 8.4

Then ./gradlew uses the distribution pinned in gradle-wrapper.properties.
