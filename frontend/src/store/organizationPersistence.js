import { clearSavedOrganization, saveOrganization } from '../organization/selectionStorage'

// Keeps the remembered selection in step with the store. Only a successfully LOADED list is persisted, so a
// failed load can never erase a remembered choice, and the choice is stored under the user whose list it is.
//  - an organization is selected: it is saved for that user;
//  - the user has no organizations: the saved choice is removed.
// Logging out does not erase it on purpose: the same user gets it back at the next login. Other users never
// see it, because the storage key contains the user id.
export function watchSelection(store, storage = { save: saveOrganization, clear: clearSavedOrganization }) {
  let last = ''
  return store.subscribe(() => {
    const { userId, status, selectedId } = store.getState().organizations
    if (status !== 'loaded' || !userId) return
    const signature = userId + '|' + selectedId
    if (signature === last) return
    last = signature
    if (selectedId) storage.save(userId, selectedId)
    else storage.clear(userId)
  })
}
