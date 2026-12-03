// Autolinking: Android links NiioChatPackage; there is no iOS part yet.
module.exports = {
  dependency: {
    platforms: {
      android: {
        packageImportPath: 'import ai.niio.chat.reactnative.NiioChatPackage;',
        packageInstance: 'new NiioChatPackage()',
      },
      ios: null,
    },
  },
};
