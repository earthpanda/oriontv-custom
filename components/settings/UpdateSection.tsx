import React from "react";
import { NativeModules, Platform, StyleSheet, View } from "react-native";
import Constants from "expo-constants";
import { ThemedText } from "../ThemedText";
import { StyledButton } from "../StyledButton";

export function UpdateSection({ preferredFocus = false }: { preferredFocus?: boolean }) {
  const updater = NativeModules.OrionAppUpdate;
  return (
    <View style={styles.section}>
      <ThemedText style={styles.title}>应用更新</ThemedText>
      <ThemedText style={styles.version}>当前版本 v{Constants.expoConfig?.version}</ThemedText>
      <StyledButton hasTVPreferredFocus={preferredFocus} disabled={!updater}
        onPress={() => updater?.check()} text="检查更新" />
    </View>
  );
}

const styles = StyleSheet.create({
  section: {
    marginBottom: 24,
    padding: 16,
    backgroundColor: "rgba(255, 255, 255, 0.05)",
    borderRadius: 8,
  },
  title: {
    fontSize: Platform.isTV ? 24 : 20,
    fontWeight: "bold",
    marginBottom: 16,
  },
  version: {
    fontSize: Platform.isTV ? 18 : 16,
    marginBottom: 12,
  },
});
